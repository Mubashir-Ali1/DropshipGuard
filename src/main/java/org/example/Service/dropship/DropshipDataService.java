package org.example.Service.dropship;

import org.example.Service.aliexpress.AliExpressRefParser;
import org.example.Service.team.ActivityService;
import org.example.Service.team.TrashService;
import org.example.config.access.OrderLimits;
import org.example.entity.Client;
import org.example.entity.TrashItem;
import org.example.common.BusinessException;
import org.example.config.access.HiddenFieldsModule;
import org.example.config.access.Perm;
import org.example.Util.TrackingNumber;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProduct;
import org.example.entity.DropshipReading;
import org.example.entity.DropshipRefund;
import org.example.entity.Item;
import org.example.entity.SupplierClaim;
import org.example.enums.RefundType;
import org.example.enums.ReturnReason;
import org.example.enums.SupplierClaimStatus;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * A client's dropshipping orders, products and last AliExpress readings — the server is the only place they live.
 * Every change is checked here (the pages check the same rules first, for instant feedback): one order per eBay order
 * number, one product per name / eBay item number / AliExpress product, no stock items, sensible amounts and dates.
 * Edits name the revision they started from; an older one is refused (changed on another computer).
 */
@Service
public class DropshipDataService {

    private static final Logger LOG = LoggerFactory.getLogger(DropshipDataService.class);

    public static final String ORDERS = "dropship_orders";
    public static final String PRODUCTS = "dropship_products";
    public static final String READINGS = "dropship_readings";

    public static final List<String> STATUSES = List.of("Pending", "Ordered", "Dispatched", "Delivered", "Refunded", "Cancelled");
    public static final int MAX_TITLE = 120;
    public static final int MAX_SUPPLIER_LINK = 2_000;
    public static final int MAX_ITEM_NUMBER = 40;
    public static final int MAX_ORDER_NUMBER = 40;
    public static final int MAX_BUYER = 80;
    public static final int MAX_QTY = 999;
    public static final BigDecimal MAX_MONEY = new BigDecimal("100000");

    private final ClientRepository clients;
    private final ItemRepository items;
    private final MongoTemplate mongo;
    private final TrashService trash;
    private final ActivityService activity;

    public DropshipDataService(ClientRepository clients, ItemRepository items, MongoTemplate mongo,
                               TrashService trash, ActivityService activity) {
        this.clients = clients;
        this.items = items;
        this.mongo = mongo;
        this.trash = trash;
        this.activity = activity;
    }

    // ================================================================ views and inputs

    public record View(String clientId, List<DropshipOrder> orders, List<DropshipProduct> products, Map<String, DropshipReading> readings) {
    }

    /** A product as typed on the page. */
    /** defaultPostage: postage per order when not bought on the marketplace (null on update = keep). */
    public record ProductInput(String title, String itemNumber, String aliexpressUrl, Long revision, BigDecimal defaultPostage) {
    }

    /**
     * An order as typed on the page. itemId = the product; or newProduct to create the product with the order.
     * unitCost (optional) becomes the product's "last unit cost".
     * adFees / vat / cancelledLoss: null keeps the saved figure on an edit (older pages don't send them), 0 on a new order.
     * itemVariation: the listing's variation, when the same listing is in one order twice (null on an edit = keep).
     */
    public record OrderInput(String itemId, ProductInput newProduct, Instant date, String orderNumber, BigDecimal itemPrice, Integer quantity,
                             BigDecimal shippingCharged, BigDecimal shippingCost, BigDecimal ebayFees, BigDecimal otherCharges,
                             BigDecimal productCost, BigDecimal unitCost, String buyer, String trackingNumber, String country, String status, String notes,
                             String supplierName, String supplierEmail, String supplierPhone, String supplierLink, Long revision,
                             BigDecimal adFees, BigDecimal vat, BigDecimal cancelledLoss, String itemVariation) {
    }

    public record OrderSaved(DropshipOrder order, DropshipProduct product, boolean productCreated) {
    }

    /**
     * Refund to the buyer and / or claim against the supplier, as typed in the Refund window.
     * type null = no money back to the buyer (a supplier claim only); claimStatus null = no supplier claim.
     */
    public record RefundInput(RefundType type, BigDecimal amount, ReturnReason reason, Boolean itemReturned, String returnTrackingNumber,
                              BigDecimal returnShippingCost, BigDecimal ebayFeeCredit, LocalDate refundDate, String note,
                              SupplierClaimStatus claimStatus, BigDecimal claimAmount, LocalDate claimDate, String claimNote,
                              Long revision) {
    }

    public record ProductSaved(DropshipProduct product, int ordersUpdated, boolean linkChanged) {
    }

    public record Deleted(String id, int ordersDeleted) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startUp() {
        try {
            mongo.indexOps(ORDERS).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("date", Sort.Direction.DESC).named("do_client_date"));
            mongo.indexOps(ORDERS).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("orderKey", Sort.Direction.ASC).named("do_client_order"));
            mongo.indexOps(ORDERS).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("itemId", Sort.Direction.ASC).named("do_client_item"));
            mongo.indexOps(PRODUCTS).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).named("dp_client"));
            mongo.indexOps(READINGS).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("productId", Sort.Direction.ASC)
                    .unique().named("dr_client_product_unique"));
        } catch (Exception e) {
            LOG.error("Dropshipping indexes couldn't be created", e);
        }
    }

    // ================================================================ read

    public View get(String clientId) {
        String cid = requireClient(clientId);
        List<DropshipOrder> orders = mongo.find(new Query(Criteria.where("clientId").is(cid))
                .with(Sort.by(Sort.Order.desc("date"), Sort.Order.desc("createdAt"))), DropshipOrder.class, ORDERS);
        List<DropshipProduct> products = mongo.find(new Query(Criteria.where("clientId").is(cid))
                .with(Sort.by(Sort.Order.desc("createdAt"))), DropshipProduct.class, PRODUCTS);
        Map<String, DropshipReading> readings = new LinkedHashMap<>();
        for (DropshipReading r : mongo.find(new Query(Criteria.where("clientId").is(cid)), DropshipReading.class, READINGS)) {
            readings.put(r.getProductId(), r);
        }
        return new View(cid, orders, products, readings);
    }

    // ================================================================ orders

    public OrderSaved createOrder(String clientId, OrderInput in, String userId) {
        String cid = requireClient(clientId);
        if (in == null) {
            throw BusinessException.badRequest("Send the order to save.");
        }
        DropshipOrder o = new DropshipOrder();
        o.setClientId(cid);
        applyOrderFields(o, in, cid, null);
        OrderLimits.check(null, OrderLimits.dayOf(o.getDate()), "add");

        DropshipProduct product;
        boolean created = false;
        if (in.newProduct() != null) {
            product = buildNewProduct(cid, in.newProduct(), userId);
            created = true;
        } else {
            product = findProduct(cid, in.itemId());
            if ("stock".equals(product.getSourcingType())) {
                throw BusinessException.badRequest("\"" + product.getTitle() + "\" is a stock item. Record it on the Stock orders page.");
            }
            // A new product can't have orders yet; an existing one can't be in this order twice.
            checkDuplicate(cid, o.getOrderKey(), lineKey(product.getId(), o.getItemVariation()), null, o.getOrderNumber(), product.getTitle());
        }
        Instant now = Instant.now();
        if (created) {
            product = mongo.insert(product, PRODUCTS);
        }
        copyProduct(o, product);
        o.setLineKey(lineKey(product.getId(), o.getItemVariation()));
        if (costsHidden()) {
            // A team member who can't see costs doesn't type one: the product's last unit cost is used,
            // or none (the order then shows up as missing its cost for the VA).
            o.setProductCost(product.getLastUnitCost() == null ? null
                    : product.getLastUnitCost().multiply(BigDecimal.valueOf(o.getQuantity())).setScale(2, RoundingMode.HALF_UP));
        }
        o.setCreatedAt(now);
        o.setCreatedBy(userId);
        o.setUpdatedAt(now);
        o.setUpdatedBy(userId);
        try {
            o = mongo.insert(o, ORDERS);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw BusinessException.conflict("Order " + o.getOrderNumber() + " was just added (maybe by someone else). Refresh to see it.");
        }
        product = rememberUnitCost(product, costsHidden() ? null : in.unitCost(), userId);
        activity.record(cid, ActivityService.DROPSHIP, "ADDED", "Added order " + o.getOrderNumber() + " (" + o.getItemTitle() + ")", o.getId());
        return new OrderSaved(o, product, created);
    }

    public OrderSaved updateOrder(String clientId, String orderId, OrderInput in, String userId) {
        String cid = requireClient(clientId);
        if (in == null) {
            throw BusinessException.badRequest("Send the order to save.");
        }
        DropshipOrder o = findOrder(cid, orderId);
        checkRevision(in.revision(), o.getRevision(), "order");
        OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "change");
        String cur = currencyOf(cid);
        Map<String, String> before = snapshot(o, cur);
        DropshipProduct product = findProduct(cid, in.itemId() == null || in.itemId().isBlank() ? o.getItemId() : in.itemId());
        if ("stock".equals(product.getSourcingType()) && !product.getId().equals(o.getItemId())) {
            throw BusinessException.badRequest("\"" + product.getTitle() + "\" is a stock item. Record it on the Stock orders page.");
        }
        applyOrderFields(o, in, cid, o.getId());
        OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "change");
        checkDuplicate(cid, o.getOrderKey(), lineKey(product.getId(), o.getItemVariation()), o.getId(), o.getOrderNumber(), product.getTitle());
        copyProduct(o, product);
        o.setLineKey(lineKey(product.getId(), o.getItemVariation()));
        o.setUpdatedAt(Instant.now());
        o.setUpdatedBy(userId);
        o = save(o, ORDERS, "order");
        product = rememberUnitCost(product, costsHidden() ? null : in.unitCost(), userId);
        var changes = ActivityService.diff(before, snapshot(o, cur));
        if (!changes.isEmpty()) {
            activity.record(cid, ActivityService.DROPSHIP, "CHANGED", "Changed order " + o.getOrderNumber(), changes, o.getId());
        }
        return new OrderSaved(o, product, false);
    }

    /**
     * Stores how an order line came from the capture extension, and the page facts that aren't typed fields: an open
     * return (badge only) and a cancelled order's kept loss. Null leaves a value as it is.
     */
    public DropshipOrder recordCapture(String clientId, String orderId, org.example.entity.CaptureInfo info, Instant returnOpenAt,
                                       BigDecimal cancelledLoss) {
        String cid = requireClient(clientId);
        Update u = new Update().set("capture", info).inc("revision", 1);
        if (returnOpenAt != null) {
            u.set("returnOpenAt", returnOpenAt);
        }
        if (cancelledLoss != null) {
            u.set("cancelledLoss", money(cancelledLoss, "The cancelled order's loss"));
        }
        mongo.updateFirst(new Query(Criteria.where("_id").is(orderId).and("clientId").is(cid)), u, DropshipOrder.class, ORDERS);
        return findOrder(cid, orderId);
    }

    public DropshipOrder setStatus(String clientId, String orderId, String status, String userId) {
        String cid = requireClient(clientId);
        DropshipOrder o = findOrder(cid, orderId);
        String s = status(status);
        if (s.equals(o.getStatus())) {
            return o;
        }
        OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "change");
        checkStatusChange(o, s);
        activity.record(cid, ActivityService.DROPSHIP, "STATUS", "Order " + o.getOrderNumber() + " is now " + s,
                List.of(new org.example.entity.ActivityEntry.Change("Status", o.getStatus(), s)), o.getId());
        o.setStatus(s);
        o.setUpdatedAt(Instant.now());
        o.setUpdatedBy(userId);
        // A status change on its own doesn't need the latest revision: retry once if someone saved in between.
        try {
            return mongo.save(o, ORDERS);
        } catch (OptimisticLockingFailureException e) {
            DropshipOrder fresh = findOrder(cid, orderId);
            checkStatusChange(fresh, s);
            fresh.setStatus(s);
            fresh.setUpdatedAt(Instant.now());
            fresh.setUpdatedBy(userId);
            return save(fresh, ORDERS, "order");
        }
    }

    public Deleted deleteOrder(String clientId, String orderId) {
        String cid = requireClient(clientId);
        DropshipOrder o = findOrder(cid, orderId);
        OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "delete");
        trash.put(TrashItem.DROP_ORDER, cid, "Order " + o.getOrderNumber(), orderDetail(o, currencyOf(cid)), o);
        mongo.remove(new Query(Criteria.where("_id").is(o.getId()).and("clientId").is(cid)), ORDERS);
        activity.record(cid, ActivityService.DROPSHIP, "DELETED", "Deleted order " + o.getOrderNumber() + " (moved to Trash)", o.getId());
        return new Deleted(o.getId(), 1);
    }

    /**
     * Deletes several orders of a client at once (the row checkboxes), each to the Trash like a single delete.
     * Every order is checked first (the role's limits), so either all of them go or none. Orders already deleted
     * elsewhere are skipped.
     */
    public Deleted deleteOrders(String clientId, List<String> orderIds) {
        String cid = requireClient(clientId);
        List<DropshipOrder> found = mongo.find(new Query(Criteria.where("_id").in(orderIds).and("clientId").is(cid)), DropshipOrder.class, ORDERS);
        for (DropshipOrder o : found) {
            try {
                OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "delete");
            } catch (BusinessException e) {
                throw new BusinessException(e.getCode(), "Order " + o.getOrderNumber() + ": " + e.getMessage() + " Nothing was deleted.");
            }
        }
        String currency = currencyOf(cid);
        for (DropshipOrder o : found) {
            trash.put(TrashItem.DROP_ORDER, cid, "Order " + o.getOrderNumber(), orderDetail(o, currency), o);
            mongo.remove(new Query(Criteria.where("_id").is(o.getId()).and("clientId").is(cid)), ORDERS);
            activity.record(cid, ActivityService.DROPSHIP, "DELETED", "Deleted order " + o.getOrderNumber() + " (moved to Trash)", o.getId());
        }
        return new Deleted(null, found.size());
    }

    /** Puts an order from the Trash back. Refused when its order number was added again meanwhile. */
    public DropshipOrder restoreOrder(DropshipOrder o) {
        String cid = requireRestoreClient(o.getClientId());
        if (o.getId() != null && mongo.exists(new Query(Criteria.where("_id").is(o.getId())), ORDERS)) {
            throw BusinessException.conflict("Order " + o.getOrderNumber() + " is already back in the orders.");
        }
        if (o.getLineKey() == null) {
            o.setLineKey(lineKey(o.getItemId(), o.getItemVariation()));
        }
        if (o.getOrderKey() != null && mongo.exists(new Query(Criteria.where("clientId").is(cid).and("orderKey").is(o.getOrderKey())
                .and("lineKey").is(o.getLineKey())), ORDERS)) {
            throw BusinessException.conflict("Order " + o.getOrderNumber() + " was added again after it was deleted. "
                    + "Delete the new one first if you want this one back.");
        }
        if (o.getItemId() == null || !mongo.exists(new Query(Criteria.where("_id").is(o.getItemId()).and("clientId").is(cid)), PRODUCTS)) {
            throw BusinessException.conflict("The product of order " + o.getOrderNumber() + " (" + o.getItemTitle()
                    + ") was deleted. Restore the product from the Trash first, or add the order again.");
        }
        o.setRevision(null);
        o.setUpdatedAt(Instant.now());
        DropshipOrder back = mongo.insert(o, ORDERS);
        activity.record(cid, ActivityService.DROPSHIP, "RESTORED", "Restored order " + o.getOrderNumber() + " from the Trash", back.getId());
        return back;
    }

    /** Puts a deleted product back with its orders. Orders whose number was added again meanwhile stay out. */
    public int restoreProduct(TrashItem.ProductBundle b) {
        DropshipProduct p = b.getProduct();
        String cid = requireRestoreClient(p.getClientId());
        if (mongo.exists(new Query(Criteria.where("_id").is(p.getId())), PRODUCTS)) {
            throw BusinessException.conflict("\"" + p.getTitle() + "\" is already back in the products.");
        }
        DropshipProduct same = mongo.findOne(new Query(Criteria.where("clientId").is(cid).and("titleKey").is(p.getTitleKey())), DropshipProduct.class, PRODUCTS);
        if (same != null) {
            throw BusinessException.conflict("A product named \"" + p.getTitle() + "\" was added again after this one was deleted. "
                    + "Rename or delete it first if you want this one back.");
        }
        p.setRevision(null);
        mongo.insert(p, PRODUCTS);
        int back = 0;
        for (DropshipOrder o : b.getOrders()) {
            if (o.getLineKey() == null) {
                o.setLineKey(lineKey(o.getItemId(), o.getItemVariation()));
            }
            boolean taken = (o.getId() != null && mongo.exists(new Query(Criteria.where("_id").is(o.getId())), ORDERS))
                    || (o.getOrderKey() != null && mongo.exists(new Query(Criteria.where("clientId").is(cid).and("orderKey").is(o.getOrderKey())
                    .and("lineKey").is(o.getLineKey())), ORDERS));
            if (!taken) {
                o.setRevision(null);
                mongo.insert(o, ORDERS);
                back++;
            }
        }
        activity.record(cid, ActivityService.DROPSHIP, "RESTORED", "Restored product \"" + p.getTitle() + "\" and " + back
                + " order" + (back == 1 ? "" : "s") + " from the Trash", p.getId());
        return back;
    }

    private String requireRestoreClient(String clientId) {
        if (clientId == null || !clients.existsById(clientId)) {
            throw BusinessException.conflict("Its client was deleted, so it can't come back.");
        }
        return clientId;
    }

    private String currencyOf(String cid) {
        return clients.findById(cid).map(Client::getClientCurrency).orElse(null);
    }

    /** The order's fields as the activity log shows them. */
    static Map<String, String> snapshot(DropshipOrder o, String cur) {
        return ActivityService.fields(cur)
                .text("Date", o.getDate() == null ? null : OrderLimits.dayOf(o.getDate()))
                .text("Order number", o.getOrderNumber())
                .text("Product", o.getItemTitle())
                .money("Sale price", o.getItemPrice())
                .text("Quantity", o.getQuantity())
                .money("Buyer shipping", o.getShippingCharged())
                .money("Shipping cost", o.getShippingCost())
                .money("Marketplace fees", o.getEbayFees())
                .money("Other charges", o.getOtherCharges())
                .money("Ad fees", o.getAdFees())
                .money("VAT", o.getVat())
                .money("Cancelled loss", o.getCancelledLoss())
                .text("Variation", o.getItemVariation())
                .money("Item cost", o.getProductCost())
                .text("Buyer", o.getBuyer())
                .text("Tracking", o.getTrackingNumber())
                .text("Country", o.getCountry())
                .text("Status", o.getStatus())
                .text("Notes", o.getNotes())
                .map();
    }

    private static String orderDetail(DropshipOrder o, String cur) {
        String day = o.getDate() == null ? "" : OrderLimits.dayOf(o.getDate()) + " · ";
        return day + nz(o.getItemTitle()) + " · " + (o.getQuantity() == null ? 1 : o.getQuantity()) + " × "
                + ActivityService.money(nzMoney(o.getItemPrice()), cur);
    }

    /** The caller is a team member whose role hides costs: what they send can't change (or clear) a cost. */
    private static boolean costsHidden() {
        return HiddenFieldsModule.hiddenFromCaller(Perm.DROP_COSTS);
    }

    private void applyOrderFields(DropshipOrder o, OrderInput in, String cid, String selfId) {
        Integer oldQty = o.getQuantity();
        String no = cleanOrderNumber(in.orderNumber());
        if (no.isEmpty()) {
            throw BusinessException.badRequest("Enter the order number.");
        }
        if (no.length() > MAX_ORDER_NUMBER) {
            throw BusinessException.badRequest("An order number is at most " + MAX_ORDER_NUMBER + " characters.");
        }
        String key = orderKey(no);
        Instant date = in.date();
        if (date == null) {
            throw BusinessException.badRequest("Pick the order date.");
        }
        // The day is picked in the user's time zone: allow up to a day and a half ahead of the server's clock.
        if (date.isAfter(Instant.now().plus(Duration.ofHours(36)))) {
            throw BusinessException.badRequest("The order date can't be in the future.");
        }
        if (date.isBefore(LocalDate.of(2000, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))) {
            throw BusinessException.badRequest("Check the year of the order date.");
        }
        Integer qty = in.quantity();
        if (qty == null || qty < 1 || qty > MAX_QTY) {
            throw BusinessException.badRequest("Quantity is a whole number from 1 to " + MAX_QTY + ".");
        }
        BigDecimal price = money(in.itemPrice(), "The sale price");
        if (price.signum() <= 0) {
            throw BusinessException.badRequest("Enter what the buyer paid per item.");
        }
        String buyer = clean(in.buyer(), MAX_BUYER + 1);
        if (buyer.equals("—") || buyer.equals("-")) {
            buyer = "";
        }
        if (buyer.length() > MAX_BUYER) {
            throw BusinessException.badRequest("Keep the buyer name under " + MAX_BUYER + " characters.");
        }
        if (!buyer.isEmpty() && !buyer.codePoints().anyMatch(Character::isLetterOrDigit)) {
            throw BusinessException.badRequest("The buyer name needs at least one letter or number.");
        }
        o.setOrderNumber(no);
        o.setOrderKey(key);
        o.setDate(date);
        o.setQuantity(qty);
        o.setItemPrice(price);
        o.setShippingCharged(money(in.shippingCharged(), "Shipping paid by the buyer"));
        o.setShippingCost(money(in.shippingCost(), "Shipping cost"));
        o.setEbayFees(money(in.ebayFees(), "The marketplace fee"));
        o.setOtherCharges(money(in.otherCharges(), "Other charges"));
        // Left out (older pages): keep the saved figure; a new order starts at 0.
        if (in.adFees() != null || selfId == null) {
            o.setAdFees(money(in.adFees(), "Ad fees"));
        }
        if (in.vat() != null || selfId == null) {
            o.setVat(money(in.vat(), "VAT"));
        }
        if (in.cancelledLoss() != null || selfId == null) {
            o.setCancelledLoss(money(in.cancelledLoss(), "The cancelled order's loss"));
        }
        if (in.itemVariation() != null || selfId == null) {
            String variation = clean(in.itemVariation(), 121);
            if (variation.length() > 120) {
                throw BusinessException.badRequest("Keep the variation under 120 characters.");
            }
            o.setItemVariation(variation.isEmpty() ? null : variation);
        }
        if (costsHidden()) {
            // Keep the saved cost (they never saw it); a new quantity changes it in proportion.
            BigDecimal kept = o.getProductCost();
            if (kept != null && oldQty != null && oldQty > 0 && oldQty != qty.intValue()) {
                kept = kept.multiply(BigDecimal.valueOf(qty)).divide(BigDecimal.valueOf(oldQty), 2, RoundingMode.HALF_UP);
            }
            o.setProductCost(kept);
        } else {
            BigDecimal cost = in.productCost() != null ? in.productCost()
                    : in.unitCost() == null ? null : in.unitCost().multiply(BigDecimal.valueOf(qty));
            o.setProductCost(money(cost, "The item cost"));
        }
        o.setBuyer(buyer);
        // Left out (older pages): keep the saved one. A new order starts with none.
        if (in.trackingNumber() != null || o.getTrackingNumber() == null) {
            o.setTrackingNumber(TrackingNumber.clean(in.trackingNumber()));
        }
        String next = status(in.status());
        checkStatusChange(o, next);
        o.setStatus(next);
        o.setCountry(orDash(clean(in.country(), 60)));
        o.setNotes(clean(in.notes(), 2000));
        o.setSupplierName(clean(in.supplierName(), 200));
        o.setSupplierEmail(clean(in.supplierEmail(), 200));
        o.setSupplierPhone(clean(in.supplierPhone(), 60));
        o.setSupplierLink(clean(in.supplierLink(), 2000));
        refundStillFits(o);
    }

    // ================================================================ refunds & supplier claims

    /** Records (or replaces) the refund to the buyer and the claim against the supplier of an order. */
    public DropshipOrder saveRefund(String clientId, String orderId, RefundInput in, String userId) {
        String cid = requireClient(clientId);
        if (in == null) {
            throw BusinessException.badRequest("Send the refund to save.");
        }
        DropshipOrder o = findOrder(cid, orderId);
        checkRevision(in.revision(), o.getRevision(), "order");
        OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "change");
        if (costsHidden()) {
            in = keepClaim(in, o.getSupplierClaim());
        }
        if (DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
            throw BusinessException.badRequest("This order was cancelled, so the buyer was never charged. There's nothing to refund.");
        }
        if (in.type() == null && in.claimStatus() == null) {
            throw BusinessException.badRequest("Choose a refund to the buyer or a supplier claim. To clear both, use Remove.");
        }
        Instant now = Instant.now();
        // The order day was picked in the user's time zone: allow a day of slack.
        LocalDate earliest = o.getDate() == null ? null : o.getDate().atZone(ZoneOffset.UTC).toLocalDate().minusDays(1);
        String cur = currency(cid);

        DropshipRefund r = null;
        if (in.type() != null) {
            BigDecimal gross = DropshipProfitMath.gross(o);
            if (gross.signum() == 0) {
                throw BusinessException.badRequest("This order's amount is 0, so there's no money to refund. Edit the order's price first.");
            }
            BigDecimal amount;
            if (in.type() == RefundType.FULL) {
                amount = gross;
            } else {
                if (in.amount() == null) {
                    throw BusinessException.badRequest("Enter how much you refunded.");
                }
                amount = money(in.amount(), "The refund");
                if (amount.signum() <= 0) {
                    throw BusinessException.badRequest("A partial refund must be more than 0.");
                }
                if (amount.compareTo(gross) > 0) {
                    throw BusinessException.badRequest("You can't refund more than the buyer paid (" + fmt(gross, cur) + ").");
                }
                if (amount.compareTo(gross) == 0) {
                    throw BusinessException.badRequest("That's the whole order amount (" + fmt(gross, cur) + "). Choose \"Full refund\" instead.");
                }
            }
            boolean returned = Boolean.TRUE.equals(in.itemReturned());
            if (returned && !wasDispatched(o)) {
                throw BusinessException.badRequest("This order was never dispatched, so nothing can come back. Choose \"Buyer keeps it\".");
            }
            BigDecimal label = money(in.returnShippingCost(), "The return label");
            if (label.signum() > 0 && !returned) {
                throw BusinessException.badRequest("A return label only applies when the buyer sent the item back. Leave it at 0.");
            }
            BigDecimal fees = nzMoney(o.getEbayFees());
            BigDecimal credit = money(in.ebayFeeCredit(), "The marketplace fee credit");
            if (credit.compareTo(fees) > 0) {
                throw BusinessException.badRequest(fees.signum() == 0
                        ? "No marketplace fee is recorded on this order, so the marketplace can't give any back. Leave the fee credit at 0."
                        : "The marketplace can't give back more than the fee you paid on this order (" + fmt(fees, cur) + ").");
            }
            r = new DropshipRefund();
            r.setType(in.type());
            r.setAmount(amount);
            r.setReason(in.reason() == null ? ReturnReason.OTHER : in.reason());
            r.setItemReturned(returned);
            r.setReturnTrackingNumber(returned ? TrackingNumber.clean(in.returnTrackingNumber()) : "");
            r.setReturnShippingCost(label);
            r.setEbayFeeCredit(credit);
            r.setRefundDate(day(in.refundDate(), earliest, "refund"));
            r.setNote(clean(in.note(), 500));
            r.setRecordedAt(o.getRefund() != null && o.getRefund().getRecordedAt() != null ? o.getRefund().getRecordedAt() : now);
            r.setUpdatedAt(now);
        }

        SupplierClaim c = null;
        if (in.claimStatus() != null) {
            BigDecimal paid = paidToSupplier(o);
            BigDecimal amount = in.claimStatus() == SupplierClaimStatus.REJECTED ? BigDecimal.ZERO.setScale(2)
                    : money(in.claimAmount(), "The claim amount");
            if (in.claimStatus() == SupplierClaimStatus.RECOVERED && amount.signum() <= 0) {
                throw BusinessException.badRequest("Enter how much the supplier gave back.");
            }
            if (amount.signum() > 0 && paid.signum() == 0) {
                throw BusinessException.badRequest("This order has no item cost or shipping cost, so there's nothing to get back from the supplier. "
                        + "Add what you paid on the order first.");
            }
            if (amount.compareTo(paid) > 0) {
                throw BusinessException.badRequest("The supplier can't give back more than you paid for this order "
                        + "(item cost + shipping = " + fmt(paid, cur) + ").");
            }
            c = new SupplierClaim();
            c.setStatus(in.claimStatus());
            c.setAmount(amount);
            c.setDate(day(in.claimDate(), earliest, "claim"));
            c.setNote(clean(in.claimNote(), 300));
            c.setUpdatedAt(now);
        }

        if (r != null && r.getType() == RefundType.FULL) {
            if (!DropshipProfitMath.REFUNDED.equals(o.getStatus())) {
                o.setStatusBeforeRefund(o.getStatus());
                o.setStatus(DropshipProfitMath.REFUNDED);
            }
        } else if (DropshipProfitMath.REFUNDED.equals(o.getStatus())) {
            // Not a full refund any more: the order is back to where it was.
            o.setStatus(statusBefore(o));
            o.setStatusBeforeRefund(null);
        }
        o.setRefund(r);
        o.setSupplierClaim(c);
        o.setUpdatedAt(now);
        o.setUpdatedBy(userId);
        DropshipOrder saved = save(o, ORDERS, "order");
        activity.record(cid, ActivityService.DROPSHIP, "REFUND", "Saved the refund / supplier claim of order " + o.getOrderNumber(), o.getId());
        return saved;
    }

    /**
     * A supplier claim is money for the item cost: a team member who can't see costs neither sees nor changes it.
     * What they send for it is replaced by the claim already saved (none stays none).
     */
    static RefundInput keepClaim(RefundInput in, SupplierClaim saved) {
        return new RefundInput(in.type(), in.amount(), in.reason(), in.itemReturned(), in.returnTrackingNumber(), in.returnShippingCost(),
                in.ebayFeeCredit(), in.refundDate(), in.note(),
                saved == null ? null : saved.getStatus(), saved == null ? null : saved.getAmount(),
                saved == null ? null : saved.getDate(), saved == null ? null : saved.getNote(), in.revision());
    }

    /** Removes the refund and the supplier claim. A full refund's order goes back to the status it had before. */
    public DropshipOrder removeRefund(String clientId, String orderId, String userId) {
        String cid = requireClient(clientId);
        DropshipOrder o = findOrder(cid, orderId);
        OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "change");
        boolean keepClaim = costsHidden() && o.getSupplierClaim() != null;
        if (keepClaim && o.getRefund() == null) {
            throw BusinessException.badRequest("This order has no refund to remove.");
        }
        if (o.getRefund() == null && o.getSupplierClaim() == null) {
            throw BusinessException.badRequest("This order has no refund or supplier claim to remove.");
        }
        boolean wasFull = o.getRefund() != null && o.getRefund().getType() == RefundType.FULL;
        if (wasFull && DropshipProfitMath.REFUNDED.equals(o.getStatus())) {
            o.setStatus(statusBefore(o));
        }
        o.setStatusBeforeRefund(null);
        o.setRefund(null);
        if (!keepClaim) {
            o.setSupplierClaim(null);
        }
        o.setUpdatedAt(Instant.now());
        o.setUpdatedBy(userId);
        DropshipOrder saved = save(o, ORDERS, "order");
        activity.record(cid, ActivityService.DROPSHIP, "REFUND", "Removed the refund" + (keepClaim ? "" : " / supplier claim")
                + " of order " + o.getOrderNumber(), o.getId());
        return saved;
    }

    /** A status change that would contradict the refund recorded on the order is refused, with what to do instead. */
    private static void checkStatusChange(DropshipOrder o, String next) {
        if (next.equals(o.getStatus())) {
            return;
        }
        DropshipRefund r = o.getRefund();
        if (DropshipProfitMath.CANCELLED.equals(next) && (r != null || o.getSupplierClaim() != null)) {
            throw BusinessException.badRequest("Order " + o.getOrderNumber() + " has a refund or supplier claim recorded. A cancelled order was "
                    + "never paid, so remove them first (Refund window), then cancel it.");
        }
        if (r != null && r.getType() == RefundType.FULL && !DropshipProfitMath.REFUNDED.equals(next)) {
            throw BusinessException.badRequest("Order " + o.getOrderNumber() + " has a full refund recorded, so it stays Refunded. "
                    + "To change its status, open its refund and remove it or make it partial.");
        }
        if (r != null && r.getType() == RefundType.PARTIAL && DropshipProfitMath.REFUNDED.equals(next)) {
            throw BusinessException.badRequest("Order " + o.getOrderNumber() + " has a partial refund recorded. "
                    + "Open its refund and change it to a full refund instead.");
        }
    }

    /** After an edit: a full refund follows the new order amount; partial refund, fee credit and claim must still fit. */
    private void refundStillFits(DropshipOrder o) {
        DropshipRefund r = o.getRefund();
        String cur = r == null && o.getSupplierClaim() == null ? null : currency(o.getClientId());
        if (r != null) {
            BigDecimal gross = DropshipProfitMath.gross(o);
            if (r.getType() == RefundType.FULL) {
                r.setAmount(gross);
            } else if (nzMoney(r.getAmount()).compareTo(gross) >= 0) {
                throw BusinessException.badRequest("The partial refund of " + fmt(r.getAmount(), cur) + " would be the whole order amount ("
                        + fmt(gross, cur) + ") or more. Change the refund first.");
            }
            if (nzMoney(r.getEbayFeeCredit()).compareTo(nzMoney(o.getEbayFees())) > 0) {
                throw BusinessException.badRequest("The refund has a marketplace fee credit of " + fmt(r.getEbayFeeCredit(), cur)
                        + ", more than the new marketplace fee (" + fmt(o.getEbayFees(), cur) + "). Change the refund first.");
            }
        }
        SupplierClaim c = o.getSupplierClaim();
        if (c != null && nzMoney(c.getAmount()).compareTo(paidToSupplier(o)) > 0) {
            throw BusinessException.badRequest("The supplier claim of " + fmt(c.getAmount(), cur) + " would be more than you paid the supplier "
                    + "(item cost + shipping = " + fmt(paidToSupplier(o), cur) + "). Change the claim first.");
        }
    }

    /** Whether the parcel left: only then can it come back. Unknown (older refunded orders) counts as dispatched. */
    private static boolean wasDispatched(DropshipOrder o) {
        String s = DropshipProfitMath.REFUNDED.equals(o.getStatus()) ? o.getStatusBeforeRefund() : o.getStatus();
        return s == null || !(s.equals("Pending") || s.equals("Ordered"));
    }

    private static String statusBefore(DropshipOrder o) {
        String s = o.getStatusBeforeRefund();
        return s != null && STATUSES.contains(s) && !DropshipProfitMath.REFUNDED.equals(s) && !DropshipProfitMath.CANCELLED.equals(s)
                ? s : "Delivered";
    }

    private static BigDecimal paidToSupplier(DropshipOrder o) {
        return nzMoney(o.getProductCost()).add(nzMoney(o.getShippingCost())).setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDate day(LocalDate value, LocalDate earliest, String what) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate d = value == null ? today : value;
        if (d.isAfter(today.plusDays(1))) {
            throw BusinessException.badRequest("The " + what + " date can't be in the future.");
        }
        if (earliest != null && d.isBefore(earliest)) {
            throw BusinessException.badRequest("The " + what + " date is before the order date. Check it.");
        }
        return d;
    }

    private String currency(String clientId) {
        return clientId == null ? null : clients.findById(clientId).map(c -> c.getClientCurrency()).orElse(null);
    }

    private static String fmt(BigDecimal v, String currency) {
        String n = nzMoney(v).setScale(2, RoundingMode.HALF_UP).toPlainString();
        return currency == null || currency.isBlank() ? n : currency.trim().toUpperCase(Locale.ROOT) + " " + n;
    }

    private static BigDecimal nzMoney(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static void copyProduct(DropshipOrder o, DropshipProduct p) {
        o.setItemId(p.getId());
        o.setItemNumber(nz(p.getItemNumber()));
        o.setItemTitle(p.getTitle());
        o.setAliexpressUrl(nz(p.getAliexpressUrl()));
        o.setSourcingType(p.getSourcingType());
    }

    private DropshipProduct rememberUnitCost(DropshipProduct p, BigDecimal unitCost, String userId) {
        if (unitCost == null || unitCost.signum() <= 0 || unitCost.compareTo(MAX_MONEY) > 0) {
            return p;
        }
        BigDecimal v = unitCost.setScale(2, RoundingMode.HALF_UP);
        if (p.getLastUnitCost() != null && p.getLastUnitCost().compareTo(v) == 0) {
            return p;
        }
        mongo.updateFirst(new Query(Criteria.where("_id").is(p.getId())),
                new Update().set("lastUnitCost", v).set("updatedAt", Instant.now()).set("updatedBy", userId).inc("revision", 1), PRODUCTS);
        return mongo.findById(p.getId(), DropshipProduct.class, PRODUCTS);
    }

    // ================================================================ products

    public DropshipProduct createProduct(String clientId, ProductInput in, String userId) {
        String cid = requireClient(clientId);
        if (in == null) {
            throw BusinessException.badRequest("Send the product to save.");
        }
        return mongo.insert(buildNewProduct(cid, in, userId), PRODUCTS);
    }

    public ProductSaved updateProduct(String clientId, String productId, ProductInput in, String userId) {
        String cid = requireClient(clientId);
        if (in == null) {
            throw BusinessException.badRequest("Send the product to save.");
        }
        DropshipProduct p = findProduct(cid, productId);
        checkRevision(in.revision(), p.getRevision(), "product");
        boolean stock = "stock".equals(p.getSourcingType());
        String title = clean(in.title(), MAX_TITLE + 1);
        String itemNo = clean(in.itemNumber(), MAX_ITEM_NUMBER + 1);
        String url = nz(in.aliexpressUrl()).trim();
        String aliId = supplierProductId(url);
        checkProduct(cid, p.getId(), title, itemNo, aliId);
        boolean itemNoChanged = !itemNo.isEmpty() && !itemNo.equalsIgnoreCase(nz(p.getItemNumber()));
        if (itemNoChanged && !stock) {
            assertNotStock(cid, itemNo);
        }
        boolean linkChanged = !Objects.equals(p.getAliProductId(), aliId);
        p.setTitle(title);
        p.setTitleKey(slug(title));
        p.setItemNumber(itemNo);
        p.setAliexpressUrl(url);
        p.setAliProductId(aliId);
        // Left out (older pages): keep the saved one.
        if (in.defaultPostage() != null) {
            p.setDefaultPostage(money(in.defaultPostage(), "The default postage"));
        }
        p.setUpdatedAt(Instant.now());
        p.setUpdatedBy(userId);
        p = save(p, PRODUCTS, "product");
        long n = mongo.updateMulti(new Query(Criteria.where("clientId").is(cid).and("itemId").is(p.getId())),
                new Update().set("itemTitle", title).set("itemNumber", itemNo).set("aliexpressUrl", url).inc("revision", 1),
                ORDERS).getModifiedCount();
        if (linkChanged) {
            mongo.remove(new Query(Criteria.where("clientId").is(cid).and("productId").is(p.getId())), READINGS);
        }
        return new ProductSaved(p, (int) n, linkChanged);
    }

    /** The product and every order of it. */
    public Deleted deleteProduct(String clientId, String productId) {
        String cid = requireClient(clientId);
        DropshipProduct p = findProduct(cid, productId);
        List<DropshipOrder> its = mongo.find(new Query(Criteria.where("clientId").is(cid).and("itemId").is(p.getId())), DropshipOrder.class, ORDERS);
        try {
            for (DropshipOrder o : its) {
                OrderLimits.check(o.getCreatedBy(), OrderLimits.dayOf(o.getDate()), "delete");
            }
        } catch (BusinessException e) {
            throw BusinessException.forbidden("Deleting \"" + p.getTitle() + "\" deletes its " + its.size()
                    + " orders too, and your role can't delete some of them. Ask your VA.");
        }
        TrashItem.ProductBundle bundle = new TrashItem.ProductBundle();
        bundle.setProduct(p);
        bundle.setOrders(its);
        trash.put(TrashItem.DROP_PRODUCT, cid, "Product " + p.getTitle(),
                its.size() + " order" + (its.size() == 1 ? "" : "s") + " with it", bundle);
        long n = mongo.remove(new Query(Criteria.where("clientId").is(cid).and("itemId").is(p.getId())), ORDERS).getDeletedCount();
        mongo.remove(new Query(Criteria.where("clientId").is(cid).and("productId").is(p.getId())), READINGS);
        mongo.remove(new Query(Criteria.where("_id").is(p.getId()).and("clientId").is(cid)), PRODUCTS);
        activity.record(cid, ActivityService.DROPSHIP, "DELETED", "Deleted product \"" + p.getTitle() + "\" and its " + n
                + " order" + (n == 1 ? "" : "s") + " (moved to Trash)", p.getId());
        return new Deleted(p.getId(), (int) n);
    }

    private DropshipProduct buildNewProduct(String cid, ProductInput in, String userId) {
        String title = clean(in.title(), MAX_TITLE + 1);
        String itemNo = clean(in.itemNumber(), MAX_ITEM_NUMBER + 1);
        String url = nz(in.aliexpressUrl()).trim();
        String aliId = supplierProductId(url);
        checkProduct(cid, null, title, itemNo, aliId);
        if (!itemNo.isEmpty()) {
            assertNotStock(cid, itemNo);
        }
        Instant now = Instant.now();
        DropshipProduct p = new DropshipProduct();
        p.setClientId(cid);
        p.setTitle(title);
        p.setTitleKey(slug(title));
        p.setItemNumber(itemNo);
        p.setAliexpressUrl(url);
        p.setAliProductId(aliId);
        p.setSourcingType("dropship");
        if (in.defaultPostage() != null) {
            p.setDefaultPostage(money(in.defaultPostage(), "The default postage"));
        }
        p.setCreatedAt(now);
        p.setCreatedBy(userId);
        p.setUpdatedAt(now);
        p.setUpdatedBy(userId);
        return p;
    }

    /**
     * The AliExpress product id of a supplier link (what the price check uses), or null. The link is optional and may
     * point to any shop; only text that isn't a link at all is refused.
     */
    static String supplierProductId(String url) {
        if (url.isEmpty()) {
            return null;
        }
        if (url.length() > MAX_SUPPLIER_LINK) {
            throw BusinessException.badRequest("Keep the supplier link under " + MAX_SUPPLIER_LINK + " characters.");
        }
        try {
            return AliExpressRefParser.productId(url);
        } catch (BusinessException notAnAliExpressProduct) {
            // another shop, or an AliExpress page that isn't a single product: kept as a plain link
        }
        String host = null;
        if (!url.chars().anyMatch(Character::isWhitespace) && !url.chars().allMatch(Character::isDigit)) {
            try {
                URI uri = URI.create(url.matches("(?i)^https?://.*") ? url : "https://" + url);
                host = uri.getHost();
            } catch (IllegalArgumentException ignored) {
                // not a link
            }
        }
        if (host == null || !host.contains(".") || host.startsWith(".") || host.endsWith(".")) {
            throw BusinessException.badRequest("That doesn't look like a link. Paste the supplier's full product link.");
        }
        return null;
    }

    /** Name / eBay item number / AliExpress product: each used by one product of the client only. */
    private void checkProduct(String cid, String selfId, String title, String itemNo, String aliId) {
        if (title.isEmpty()) {
            throw BusinessException.badRequest("Give the product a name.");
        }
        if (title.length() > MAX_TITLE) {
            throw BusinessException.badRequest("Keep the product name under " + MAX_TITLE + " characters.");
        }
        if (itemNo.length() > MAX_ITEM_NUMBER) {
            throw BusinessException.badRequest("An item number is at most " + MAX_ITEM_NUMBER + " characters.");
        }
        String key = slug(title);
        for (DropshipProduct other : mongo.find(new Query(Criteria.where("clientId").is(cid)), DropshipProduct.class, PRODUCTS)) {
            if (other.getId().equals(selfId)) {
                continue;
            }
            if (aliId != null && aliId.equals(other.getAliProductId())) {
                throw BusinessException.conflict("\"" + other.getTitle() + "\" already uses this AliExpress product.");
            }
            if (!itemNo.isEmpty() && itemNo.equalsIgnoreCase(nz(other.getItemNumber()))) {
                throw BusinessException.conflict("\"" + other.getTitle() + "\" already uses this item number.");
            }
            if (key.equals(slug(other.getTitle()))) {
                throw BusinessException.conflict("Another product is already called \"" + other.getTitle() + "\".");
            }
        }
    }

    private void assertNotStock(String cid, String itemNo) {
        Optional<Item> stock = items.findByClientIdAndItemNumber(cid, itemNo);
        if (stock.isPresent()) {
            throw BusinessException.conflict("Item #" + itemNo + " is a stock item (\"" + stock.get().getItemTitle()
                    + "\"). Record its orders on the Stock orders page.");
        }
    }

    // ================================================================ readings

    public DropshipReading saveReading(String clientId, String productId, DropshipReading in, String userId) {
        String cid = requireClient(clientId);
        DropshipProduct p = findProduct(cid, productId);
        if (in == null) {
            throw BusinessException.badRequest("Send the reading to save.");
        }
        DropshipReading r = mongo.findOne(new Query(Criteria.where("clientId").is(cid).and("productId").is(p.getId())), DropshipReading.class, READINGS);
        String id = r == null ? null : r.getId();
        in.setId(id);
        in.setClientId(cid);
        in.setProductId(p.getId());
        in.setCountry(clean(in.getCountry(), 10));
        in.setTitle(clean(in.getTitle(), 300));
        in.setCurrency(clean(in.getCurrency(), 10));
        in.setUnavailableReason(clean(in.getUnavailableReason(), 500));
        in.setFetchedAt(clean(in.getFetchedAt(), 40));
        if (in.getWarnings() != null && in.getWarnings().size() > 10) {
            in.setWarnings(in.getWarnings().subList(0, 10));
        }
        in.setSavedAt(Instant.now());
        in.setSavedBy(userId);
        return mongo.save(in, READINGS);
    }

    // ================================================================ client deleted

    public void deleteForClient(String clientId) {
        if (clientId == null) {
            return;
        }
        Query q = new Query(Criteria.where("clientId").is(clientId));
        mongo.remove(q, ORDERS);
        mongo.remove(q, PRODUCTS);
        mongo.remove(q, READINGS);
    }

    // ================================================================ helpers

    private DropshipOrder findOrder(String cid, String id) {
        DropshipOrder o = id == null ? null : mongo.findOne(new Query(Criteria.where("_id").is(id).and("clientId").is(cid)), DropshipOrder.class, ORDERS);
        if (o == null) {
            throw BusinessException.notFound("This order was deleted (maybe on another computer).");
        }
        return o;
    }

    private DropshipProduct findProduct(String cid, String id) {
        DropshipProduct p = id == null || id.isBlank() ? null
                : mongo.findOne(new Query(Criteria.where("_id").is(id).and("clientId").is(cid)), DropshipProduct.class, PRODUCTS);
        if (p == null) {
            throw BusinessException.notFound("This product was deleted (maybe on another computer). Pick the product again.");
        }
        return p;
    }

    private static void checkRevision(Long sent, Long current, String what) {
        if (sent != null && !sent.equals(current == null ? 0L : current)) {
            throw BusinessException.conflict("This " + what + " was changed on another computer or in another tab. "
                    + "The latest version is shown now — check it and save again.");
        }
    }

    private <T> T save(T entity, String collection, String what) {
        try {
            return mongo.save(entity, collection);
        } catch (OptimisticLockingFailureException e) {
            throw BusinessException.conflict("This " + what + " was changed a moment ago somewhere else. "
                    + "The latest version is shown now — check it and save again.");
        }
    }

    private static String status(String s) {
        String v = s == null ? "" : s.trim();
        for (String st : STATUSES) {
            if (st.equalsIgnoreCase(v)) {
                return st;
            }
        }
        throw BusinessException.badRequest("Choose the order status: " + String.join(", ", STATUSES) + ".");
    }

    private static BigDecimal money(BigDecimal v, String label) {
        if (v == null) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (v.signum() < 0) {
            throw BusinessException.badRequest(label + " can't be negative.");
        }
        if (v.compareTo(MAX_MONEY) > 0) {
            throw BusinessException.badRequest(label + " looks too high — check it.");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    public static String cleanOrderNumber(String v) {
        return (v == null ? "" : v).replaceAll("^[\\s\\u00A0\\u200B\\uFEFF\"'`‘’“”,;]+|[\\s\\u00A0\\u200B\\uFEFF\"'`‘’“”,;]+$", "");
    }

    /** Which line of an order: the product, plus the variation when the same listing is in the order twice. */
    public static String lineKey(String productId, String variation) {
        String v = variation == null ? "" : variation.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        return nz(productId) + "|" + v;
    }

    /** One line per product (and variation) per order number of a client. */
    private void checkDuplicate(String cid, String orderKey, String lineKey, String selfId, String orderNumber, String title) {
        Query dup = new Query(Criteria.where("clientId").is(cid).and("orderKey").is(orderKey).and("lineKey").is(lineKey));
        if (selfId != null) {
            dup.addCriteria(Criteria.where("_id").ne(selfId));
        }
        if (mongo.exists(dup, ORDERS)) {
            throw BusinessException.conflict("Order " + orderNumber + " is already recorded for \"" + title
                    + "\". Edit that order instead of adding it again.");
        }
    }

    public static String orderKey(String no) {
        return cleanOrderNumber(no).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** Same as slugify(text, 40) on the pages. */
    static String slug(String text) {
        String s = (text == null ? "" : text).trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        s = s.length() > 40 ? s.substring(0, 40) : s;
        return s.isEmpty() ? "ITEM" : s;
    }

    /** Control characters out, spaces squeezed, trimmed and cut to max. */
    private static String clean(String v, int max) {
        String s = v == null ? "" : v.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String orDash(String v) {
        return v == null || v.isEmpty() ? "—" : v;
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private String requireClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        String id = clientId.trim();
        if (!clients.existsById(id)) {
            throw BusinessException.notFound("This client doesn't exist any more. Pick another client.");
        }
        return id;
    }
}
