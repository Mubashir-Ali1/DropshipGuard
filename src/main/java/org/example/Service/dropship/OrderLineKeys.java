package org.example.Service.dropship;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * One line per item per order number, backed by unique indexes so two people saving the same order at the same
 * moment store it once. On start-up the line keys of older orders are filled in (a new field, no figure changes)
 * and the indexes are created only if no duplicates exist; otherwise the problem is logged and the app's own checks
 * keep working.
 */
@Component
public class OrderLineKeys {

    private static final Logger LOG = LoggerFactory.getLogger(OrderLineKeys.class);
    public static final String DROP_INDEX = "do_client_order_line_unique";
    public static final String STOCK_INDEX = "so_client_order_item_variation_unique";

    private final MongoTemplate mongo;

    public OrderLineKeys(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(20)
    public void prepare() {
        try {
            prepareDropship();
        } catch (Exception e) {
            LOG.error("Dropshipping order line keys couldn't be prepared", e);
        }
        try {
            prepareStock();
        } catch (Exception e) {
            LOG.error("Stock order keys couldn't be prepared", e);
        }
    }

    void prepareDropship() {
        String c = DropshipDataService.ORDERS;
        int filled = 0;
        for (Document d : mongo.getCollection(c).find(new Document("lineKey", new Document("$exists", false)))) {
            Object itemId = d.get("itemId");
            String key = DropshipDataService.lineKey(itemId == null ? null : itemId.toString(), d.getString("itemVariation"));
            mongo.updateFirst(Query.query(Criteria.where("_id").is(d.get("_id"))), new Update().set("lineKey", key), c);
            filled++;
        }
        if (filled > 0) {
            LOG.info("Filled in the line key of {} dropshipping order(s)", filled);
        }
        long dups = duplicates(c, "clientId", "orderKey", "lineKey");
        if (dups > 0) {
            LOG.warn("{} dropshipping order(s) share a client + order number + item: unique index {} not created", dups, DROP_INDEX);
            return;
        }
        mongo.indexOps(c).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("orderKey", Sort.Direction.ASC)
                .on("lineKey", Sort.Direction.ASC).unique().named(DROP_INDEX));
    }

    void prepareStock() {
        String c = "sales_order";
        long filled = mongo.updateMulti(Query.query(Criteria.where("variationKey").exists(false)), new Update().set("variationKey", ""), c)
                .getModifiedCount();
        if (filled > 0) {
            LOG.info("Filled in the variation key of {} stock order(s)", filled);
        }
        long dups = duplicates(c, "clientId", "ebayOrderNumber", "itemId", "variationKey");
        if (dups > 0) {
            LOG.warn("{} stock order(s) share a client + order number + item: unique index {} not created", dups, STOCK_INDEX);
            return;
        }
        mongo.indexOps(c).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("ebayOrderNumber", Sort.Direction.ASC)
                .on("itemId", Sort.Direction.ASC).on("variationKey", Sort.Direction.ASC).unique().named(STOCK_INDEX));
    }

    /** How many documents are in groups of two or more with the same values. */
    private long duplicates(String collection, String... fields) {
        Document id = new Document();
        for (String f : fields) {
            id.append(f, "$" + f);
        }
        List<Document> pipeline = List.of(
                new Document("$group", new Document("_id", id).append("n", new Document("$sum", 1))),
                new Document("$match", new Document("n", new Document("$gt", 1))),
                new Document("$group", new Document("_id", null).append("total", new Document("$sum", "$n"))));
        Document r = mongo.getCollection(collection).aggregate(pipeline).first();
        return r == null ? 0 : ((Number) r.get("total")).longValue();
    }
}
