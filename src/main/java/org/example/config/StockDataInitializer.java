package org.example.config;

import com.mongodb.client.MongoCollection;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.example.entity.Item;
import org.example.entity.PurchaseOrder;
import org.example.entity.ReorderSettings;
import org.example.entity.SalesOrder;
import org.example.entity.StockAlert;
import org.example.entity.StockBatch;
import org.example.enums.BatchStatus;
import org.example.repository.StockBatchRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.List;

/**
 * Runs once at startup:
 * 1. Creates the collections up front (MongoDB versions before 4.4 cannot create them inside a transaction).
 * 2. Creates the indexes the stock and order queries rely on.
 * 3. Moves stock from old items (itemQty/itemCost on the item itself) into a first batch.
 */
@Component
@RequiredArgsConstructor
public class StockDataInitializer implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(StockDataInitializer.class);
    private static final List<String> LEGACY_FIELDS = List.of("itemQty", "itemCost", "batchRound", "batchDate");

    private final MongoTemplate mongoTemplate;
    private final StockBatchRepository batchRepository;

    @Override
    public void run(ApplicationArguments args) {
        try {
            ensureCollections();
            ensureIndexes();
            migrateLegacyItems();
        } catch (Exception ex) {
            // Never block startup; the API still works, but log loudly so it gets noticed.
            LOG.error("Stock data initialisation failed", ex);
        }
        try {
            ensureAliExpressData();
        } catch (Exception ex) {
            LOG.error("AliExpress data initialisation failed", ex);
        }
    }

    /**
     * Cached AliExpress products are now per ship-to country: readings saved before had no country and were all
     * fetched for the US, so they get "US". The old one-per-product unique index is replaced by product + country.
     * Connect tickets expire on their own (TTL index).
     */
    private void ensureAliExpressData() {
        String products = mongoTemplate.getCollectionName(org.example.entity.AliExpressProduct.class);
        MongoCollection<Document> col = mongoTemplate.getCollection(products);
        long migrated = col.updateMany(new Document("country", new Document("$exists", false)),
                java.util.List.of(new Document("$set", new Document("country",
                        new Document("$ifNull", java.util.List.of("$ship_to_country", "US")))))).getModifiedCount();
        long aliased = col.updateMany(new Document("id_aliases", new Document("$exists", false)),
                java.util.List.of(new Document("$set", new Document("id_aliases", java.util.List.of("$product_id"))))).getModifiedCount();
        if (migrated > 0 || aliased > 0) {
            LOG.info("Updated {} cached AliExpress product(s) to the per-country format", Math.max(migrated, aliased));
        }
        // Readings are now per currency too: older ones get the currency AliExpress quoted them in (USD before).
        long priced = col.updateMany(new Document("currency", new Document("$exists", false)),
                java.util.List.of(new Document("$set", new Document("currency",
                        new Document("$ifNull", java.util.List.of(new Document("$arrayElemAt", java.util.List.of("$skus.currency", 0)), "USD"))))))
                .getModifiedCount();
        if (priced > 0) {
            LOG.info("Set the currency on {} cached AliExpress product(s)", priced);
        }
        for (Document idx : col.listIndexes()) {
            Document key = idx.get("key", Document.class);
            String name = idx.getString("name");
            boolean oldSingle = key != null && key.size() == 1 && key.containsKey("product_id");
            boolean oldPerCountry = "ae_product_country_unique".equals(name) || "ae_alias_country".equals(name);
            if ((oldSingle || oldPerCountry) && !"_id_".equals(name)) {
                col.dropIndex(name);
                LOG.info("Dropped old AliExpress index {}", name);
            }
        }
        mongoTemplate.indexOps(org.example.entity.AliExpressProduct.class).ensureIndex(new Index()
                .on("product_id", Sort.Direction.ASC).on("country", Sort.Direction.ASC).on("currency", Sort.Direction.ASC)
                .unique().named("ae_product_country_currency_unique"));
        mongoTemplate.indexOps(org.example.entity.AliExpressProduct.class).ensureIndex(new Index()
                .on("id_aliases", Sort.Direction.ASC).on("country", Sort.Direction.ASC).on("currency", Sort.Direction.ASC)
                .named("ae_alias_country_currency"));

        mongoTemplate.indexOps(org.example.entity.OAuthState.class).ensureIndex(new Index()
                .on("state", Sort.Direction.ASC).unique().named("oauth_state_unique"));
        mongoTemplate.indexOps(org.example.entity.OAuthState.class).ensureIndex(new Index()
                .on("expiresAt", Sort.Direction.ASC).expire(java.time.Duration.ZERO).named("oauth_state_ttl"));
    }

    private void ensureCollections() {
        for (Class<?> type : List.of(Item.class, StockBatch.class, SalesOrder.class, StockAlert.class, PurchaseOrder.class,
                ReorderSettings.class, org.example.entity.StockSnapshot.class, org.example.entity.OrderGoal.class)) {
            if (!mongoTemplate.collectionExists(type)) {
                mongoTemplate.createCollection(type);
            }
        }
    }

    private void ensureIndexes() {
        mongoTemplate.indexOps(StockBatch.class).ensureIndex(new Index()
                .on("itemId", Sort.Direction.ASC).on("purchaseDate", Sort.Direction.ASC).on("batchNumber", Sort.Direction.ASC)
                .named("item_fifo"));
        mongoTemplate.indexOps(SalesOrder.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).on("ebayOrderNumber", Sort.Direction.ASC).on("itemId", Sort.Direction.ASC)
                .unique().named("client_order_item_unique"));
        mongoTemplate.indexOps(SalesOrder.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).on("orderDate", Sort.Direction.DESC).named("client_order_date"));
        mongoTemplate.indexOps(SalesOrder.class).ensureIndex(new Index()
                .on("allocations.batchId", Sort.Direction.ASC).named("allocation_batch"));
        mongoTemplate.indexOps(StockAlert.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).on("createdDate", Sort.Direction.DESC).named("client_alert_date"));
        mongoTemplate.indexOps(PurchaseOrder.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).on("poNumber", Sort.Direction.ASC).unique().named("client_po_number_unique"));
        mongoTemplate.indexOps(PurchaseOrder.class).ensureIndex(new Index()
                .on("lines.itemId", Sort.Direction.ASC).on("status", Sort.Direction.ASC).named("po_line_item_status"));
        mongoTemplate.indexOps(StockAlert.class).ensureIndex(new Index()
                .on("itemId", Sort.Direction.ASC).on("type", Sort.Direction.ASC).on("createdDate", Sort.Direction.DESC)
                .named("item_alert_type_date"));
        mongoTemplate.indexOps(ReorderSettings.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).unique().named("reorder_client_unique"));
        mongoTemplate.indexOps(org.example.entity.StockSnapshot.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).on("date", Sort.Direction.ASC).unique().named("client_snapshot_date"));
        mongoTemplate.indexOps(StockBatch.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).named("batch_client"));
        mongoTemplate.indexOps(org.example.entity.OrderGoal.class).ensureIndex(new Index()
                .on("clientId", Sort.Direction.ASC).unique().named("goal_client_unique"));
        try {
            mongoTemplate.indexOps(Item.class).ensureIndex(new Index()
                    .on("clientId", Sort.Direction.ASC).on("itemNumber", Sort.Direction.ASC)
                    .unique().named("client_item_number_unique"));
        } catch (Exception ex) {
            LOG.warn("Could not create unique index on item(clientId, itemNumber); duplicates exist? {}", ex.getMessage());
        }
    }

    private void migrateLegacyItems() {
        MongoCollection<Document> items = mongoTemplate.getCollection(mongoTemplate.getCollectionName(Item.class));
        int migrated = 0;
        for (Document doc : items.find(new Document("itemQty", new Document("$exists", true)))) {
            String itemId = doc.getObjectId("_id").toHexString();
            Integer qty = toInt(doc.get("itemQty"));
            if (qty != null && qty > 0 && !batchRepository.existsByItemId(itemId)) {
                StockBatch batch = new StockBatch();
                batch.setClientId(doc.getString("clientId"));
                batch.setItemId(itemId);
                batch.setBatchNumber(1);
                batch.setPurchaseDate(purchaseDate(doc));
                batch.setQtyPurchased(qty);
                batch.setQtyRemaining(qty);
                batch.setItemCost(toDecimal(doc.get("itemCost")));
                batch.setExtraCost(BigDecimal.ZERO);
                batch.setCurrencyType(doc.getString("currencyType"));
                batch.setNotes("Migrated from item record");
                batch.setStatus(BatchStatus.ACTIVE);
                batch.setCreatedDate(LocalDateTime.now());
                batch.setUpdatedDate(batch.getCreatedDate());
                batchRepository.save(batch);
                migrated++;
            }
            Document unset = new Document();
            LEGACY_FIELDS.forEach(f -> unset.append(f, ""));
            items.updateOne(new Document("_id", doc.getObjectId("_id")), new Document("$unset", unset));
        }
        if (migrated > 0) {
            LOG.info("Moved stock of {} legacy item(s) into batch 1", migrated);
        }
    }

    private static LocalDate purchaseDate(Document doc) {
        Object batchDate = doc.get("batchDate");
        if (batchDate instanceof String s && !s.isBlank()) {
            try {
                return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
            } catch (DateTimeParseException ignored) {
                // fall through to createdDate
            }
        }
        Object created = doc.get("createdDate");
        if (created instanceof Date date) {
            return date.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        }
        return LocalDate.now();
    }

    private static Integer toInt(Object value) {
        return value instanceof Number n ? n.intValue() : null;
    }

    private static BigDecimal toDecimal(Object value) {
        if (value instanceof Decimal128 d) {
            return d.bigDecimalValue();
        }
        if (value instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
                return BigDecimal.ZERO;
            }
        }
        return BigDecimal.ZERO;
    }
}
