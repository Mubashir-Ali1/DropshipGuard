package org.example.Service.today;

import org.example.Service.dropship.DropshipDataService;
import org.example.common.BusinessException;
import org.example.entity.Client;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;
import org.example.entity.DropshipOrder;
import org.example.entity.SalesOrder;
import org.example.repository.ClientRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Added today" on the Add order window: the stock and dropshipping orders the user added since the start of their
 * day, across all clients — read from the orders themselves, so it's the same on every computer, shows each order's
 * current status, and drops orders deleted since.
 */
@Service
public class AddedTodayService {

    private static final Logger LOG = LoggerFactory.getLogger(AddedTodayService.class);
    public static final int MAX = 300;
    private static final String SALES = "sales_order";

    private final MongoTemplate mongo;
    private final ClientRepository clients;

    public AddedTodayService(MongoTemplate mongo, ClientRepository clients) {
        this.mongo = mongo;
        this.clients = clients;
    }

    /**
     * One order. {@code status} is the stock status name (PENDING…) or the dropshipping status; dropshipping orders
     * also carry the whole order, so the page works out the profit with the client's formula.
     */
    public record Entry(String kind, String orderId, String clientId, String clientName, String currency, String orderNumber,
                        String itemId, String title, Integer quantity, BigDecimal sale, @OnlyWith(Perm.SEE_PROFIT) BigDecimal profit, boolean profitEstimated,
                        String status, int waiting, Instant at, DropshipOrder order) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        try {
            mongo.indexOps(SALES).ensureIndex(new Index().on("createdBy", Sort.Direction.ASC).on("createdDate", Sort.Direction.DESC).named("so_created_by_date"));
            mongo.indexOps(SALES).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("createdDate", Sort.Direction.DESC).named("so_client_created"));
            mongo.indexOps(DropshipDataService.ORDERS).ensureIndex(new Index().on("createdBy", Sort.Direction.ASC).on("createdAt", Sort.Direction.DESC).named("do_created_by_date"));
        } catch (Exception e) {
            LOG.error("Added-today indexes couldn't be created", e);
        }
    }

    /** @param since the start of the user's day (their browser sends it, in their own time zone) */
    public List<Entry> list(String userId, Instant since) {
        Instant now = Instant.now();
        if (since == null || since.isAfter(now.plus(Duration.ofHours(1))) || since.isBefore(now.minus(Duration.ofHours(50)))) {
            throw BusinessException.badRequest("Say from when: the start of today.");
        }
        Map<String, Client> byId = new HashMap<>();
        clients.findByUserId(userId).forEach(c -> byId.put(c.getId(), c));

        // Stock orders added by this user; older orders don't say who added them: those on the user's own clients count.
        ZoneId zone = ZoneId.systemDefault();
        Criteria who = new Criteria().orOperator(
                Criteria.where("createdBy").is(userId),
                new Criteria().andOperator(Criteria.where("createdBy").exists(false), Criteria.where("clientId").in(byId.keySet())));
        Query sq = new Query(new Criteria().andOperator(Criteria.where("createdDate").gte(LocalDateTime.ofInstant(since, zone)), who))
                .with(Sort.by(Sort.Direction.DESC, "createdDate")).limit(MAX);
        List<SalesOrder> stock = mongo.find(sq, SalesOrder.class, SALES);

        Query dq = new Query(Criteria.where("createdBy").is(userId).and("createdAt").gte(since))
                .with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(MAX);
        List<DropshipOrder> drop = mongo.find(dq, DropshipOrder.class, DropshipDataService.ORDERS);

        // Orders the user added for someone else's client (the owner can): name that client too.
        Set<String> missing = new HashSet<>();
        stock.forEach(o -> { if (!byId.containsKey(o.getClientId())) missing.add(o.getClientId()); });
        drop.forEach(o -> { if (!byId.containsKey(o.getClientId())) missing.add(o.getClientId()); });
        missing.remove(null);
        if (!missing.isEmpty()) {
            clients.findAllById(missing).forEach(c -> byId.put(c.getId(), c));
        }

        List<Entry> out = new ArrayList<>();
        for (SalesOrder o : stock) {
            Client c = byId.get(o.getClientId());
            if (c == null) {
                continue; // client deleted
            }
            String currency = o.getCurrencyType() != null && !o.getCurrencyType().isBlank() ? o.getCurrencyType() : c.getClientCurrency();
            out.add(new Entry("stock", o.getId(), c.getId(), c.getClientName(), upper(currency), o.getEbayOrderNumber(), o.getItemId(),
                    o.getItemTitle(), o.getQuantity(), o.getSalePrice(), o.getNetProfit(), o.isProfitEstimated(),
                    o.getStatus() == null ? null : o.getStatus().name(), o.getShortageQty() == null ? 0 : o.getShortageQty(),
                    o.getCreatedDate() == null ? null : o.getCreatedDate().atZone(zone).toInstant(), null));
        }
        for (DropshipOrder o : drop) {
            Client c = byId.get(o.getClientId());
            if (c == null) {
                continue;
            }
            out.add(new Entry("dropship", o.getId(), c.getId(), c.getClientName(), upper(c.getClientCurrency()), o.getOrderNumber(), o.getItemId(),
                    o.getItemTitle(), o.getQuantity(), null, null, false, o.getStatus(), 0, o.getCreatedAt(), o));
        }
        out.sort(Comparator.comparing(Entry::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return out.size() > MAX ? out.subList(0, MAX) : out;
    }

    private static String upper(String currency) {
        return currency == null || currency.isBlank() ? "USD" : currency.trim().toUpperCase();
    }
}
