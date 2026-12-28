package org.example.Service.capture;

import org.example.Service.ItemService;
import org.example.Service.SalesOrderService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.capture.CaptureReading.ItemLine;
import org.example.Service.capture.CaptureRules.Figures;
import org.example.Service.capture.CaptureRules.PageStatus;
import org.example.Service.capture.CaptureViews.Change;
import org.example.Service.capture.CaptureViews.CheckView;
import org.example.Service.capture.CaptureViews.ClientOption;
import org.example.Service.capture.CaptureViews.LineResult;
import org.example.Service.capture.CaptureViews.LineView;
import org.example.Service.capture.CaptureViews.Proposed;
import org.example.Service.capture.CaptureViews.RefundProposal;
import org.example.Service.capture.CaptureViews.SaveView;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.dropship.DropshipDataService.OrderInput;
import org.example.Service.dropship.DropshipDataService.OrderSaved;
import org.example.Service.dropship.DropshipDataService.ProductInput;
import org.example.Service.impl.ClientSellerSettings;
import org.example.Service.impl.ClientStores;
import org.example.Service.impl.SalesOrderServiceImpl;
import org.example.Service.team.ActivityService;
import org.example.Util.TrackingNumber;
import org.example.bean.requests.AddItemReqParam;
import org.example.bean.requests.AddOrderReqParam;
import org.example.bean.requests.UpdateOrderStatusReqParam;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.config.access.Perm;
import org.example.entity.CaptureFacts;
import org.example.entity.CaptureIgnore;
import org.example.entity.CaptureInfo;
import org.example.entity.Client;
import org.example.entity.ClientStore;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProduct;
import org.example.entity.Item;
import org.example.entity.SalesOrder;
import org.example.entity.StockBatch;
import org.example.entity.TrashItem;
import org.example.enums.OrderStatus;
import org.example.enums.SellerType;
import org.example.enums.StoreSite;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The order capture extension's two calls (design sections 9, 10, 13.5): {@link #check} reads an order page and
 * says what the panel shows, saving nothing; {@link #save} acts on the user's click. Orders are saved through the same
 * services as the app's own forms, so stock, duplicates, role limits, the Trash and the activity log behave the same.
 * Profit is not worked out here: the order pages and dashboards do that as for any other order.
 */
@Service
public class CaptureService {

    private static final Logger LOG = LoggerFactory.getLogger(CaptureService.class);
    static final String IGNORED_COLLECTION = "capture_ignored";
    static final int MAX_ITEMS = 30;
    static final int MAX_LINES = 80;
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final BigDecimal MAX_MONEY = new BigDecimal("100000");
    private static final String ZONE = "capture";

    private final MongoTemplate mongo;
    private final ClientRepository clients;
    private final ItemRepository items;
    private final DropshipDataService drop;
    private final SalesOrderService sales;
    private final ItemService itemService;
    private final ActivityService activity;

    public CaptureService(MongoTemplate mongo, ClientRepository clients, ItemRepository items, DropshipDataService drop,
                          SalesOrderService sales, ItemService itemService, ActivityService activity) {
        this.mongo = mongo;
        this.clients = clients;
        this.items = items;
        this.drop = drop;
        this.sales = sales;
        this.itemService = itemService;
        this.activity = activity;
    }

    /**
     * What the user clicked. action: SAVE (default), LINK_STORE (with clientId), IGNORE or UNIGNORE.
     * lines: what to do with each item line of the page.
     */
    public record SaveRequest(CaptureReading reading, String action, String clientId, List<LineDecision> lines) {
    }

    /**
     * action: CREATE, UPDATE, ATTACH (an order typed before without an item number), CANCEL or SKIP.
     * type: DROPSHIP or STOCK, needed when the line asked for a choice. revision: the order's revision the panel showed.
     * The amounts are what the user changed in the panel (null = as proposed); a changed amount is never overwritten by
     * a later update from the page.
     */
    public record LineDecision(Integer index, String action, String type, Long revision, BigDecimal productCost, BigDecimal shippingCost,
                               BigDecimal ebayFees, BigDecimal adFees, BigDecimal vat, BigDecimal cancelledLoss) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void indexes() {
        try {
            mongo.indexOps(IGNORED_COLLECTION).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("orderKey", Sort.Direction.ASC)
                    .unique().named("ci_client_order_unique"));
            mongo.indexOps("client").ensureIndex(new Index().on("userId", Sort.Direction.ASC).on("stores.username", Sort.Direction.ASC)
                    .named("client_user_store"));
        } catch (Exception e) {
            LOG.error("Capture indexes couldn't be created", e);
        }
    }

    // ================================================================ the page, worked out

    /** One item line of the page with its share of the order's amounts and what the app already has for it. */
    static final class Line {
        int index;
        ItemLine item;
        String itemNumber;
        String variation;
        int qty;
        BigDecimal unitPrice;
        BigDecimal fees;
        BigDecimal ads;
        /** null = the page has no label line. */
        BigDecimal label;
        BigDecimal postageIn;
        BigDecimal refundToBuyer;
        BigDecimal marketplacePaid;
        BigDecimal sellerRefund;
        DropshipProduct product;
        Item stockItem;
        DropshipOrder dropOrder;
        SalesOrder stockOrder;
        DropshipOrder manual;
        TrashItem trash;
    }

    record Page(CaptureReading r, String orderNo, String orderKey, LocalDate day, Client client, Figures f,
                CaptureRules.Check check, PageStatus ps, List<Line> lines) {
    }

    // ================================================================ check

    public CheckView check(AuthUser me, CaptureReading r) {
        validate(r);
        String business = business(me);
        Client client = clientOfStore(business, r.storeUsername());
        if (client == null) {
            return state(CaptureViews.STORE_NOT_LINKED, "Store " + ClientStores.usernameOf(r.storeUsername())
                    + " isn't linked to a client yet. Choose the client it belongs to.", null, linkOptions(me, business));
        }
        String refusal = refusal(me, client, r);
        if (refusal != null) {
            return state(refusal.startsWith("WRONG_CURRENCY:") ? CaptureViews.WRONG_CURRENCY : CaptureViews.NOT_ALLOWED,
                    refusal.replaceFirst("^WRONG_CURRENCY:", ""), client, List.of());
        }
        Page p = page(client, r);
        if (isIgnored(client.getId(), p.orderKey())) {
            return new CheckView(CaptureViews.IGNORED, "You chose to ignore this order (test or personal sale).", client.getId(),
                    client.getClientName(), client.getClientCurrency(), p.check().name(), null, null, p.ps().status(), p.ps().returnOpen(),
                    List.of(), List.of(), null, null, List.of(), List.of());
        }
        return view(me, p, business);
    }

    private static CheckView state(String state, String message, Client c, List<ClientOption> linkTo) {
        return new CheckView(state, message, c == null ? null : c.getId(), c == null ? null : c.getClientName(),
                c == null ? null : c.getClientCurrency(), null, null, null, null, false, List.of(), List.of(), null, null, List.of(), linkTo);
    }

    /** Why the user can't use this client's page at all (null = they can), "WRONG_CURRENCY:" first for a currency clash. */
    private static String refusal(AuthUser me, Client client, CaptureReading r) {
        if (!me.seesClient(client.getId())) {
            return "This store belongs to " + client.getClientName() + ", which isn't given to you. Ask your VA.";
        }
        if (!me.can(Perm.DROP_VIEW) && !me.can(Perm.STOCK_VIEW)) {
            return "Your role can't see orders. Ask your VA.";
        }
        String cur = currencyOf(r);
        String clientCur = client.getClientCurrency() == null ? "" : client.getClientCurrency().trim().toUpperCase(Locale.ROOT);
        if (!clientCur.isEmpty() && !clientCur.equals(cur)) {
            return "WRONG_CURRENCY:This order is in " + cur + " but " + client.getClientName() + " uses " + clientCur
                    + ". Check the store link, or change the client's currency.";
        }
        return null;
    }

    Page page(Client client, CaptureReading r) {
        String orderNo = DropshipDataService.cleanOrderNumber(r.orderNumber());
        String key = DropshipDataService.orderKey(orderNo);
        LocalDate day = r.soldDate() == null ? LocalDate.now(ZoneOffset.UTC) : r.soldDate();
        Figures f = CaptureRules.figures(r.money());
        PageStatus ps = CaptureRules.status(r.statusTexts(), r.banners(), f);
        List<BigDecimal> w = CaptureRules.weights(r.items());
        List<BigDecimal> fees = CaptureRules.split(f.fees(), w);
        List<BigDecimal> ads = CaptureRules.split(f.adFees(), w);
        List<BigDecimal> label = f.postageLabel() == null ? null : CaptureRules.split(f.postageLabel(), w);
        List<BigDecimal> postage = CaptureRules.split(f.sellerPostage(), w);
        List<BigDecimal> refund = CaptureRules.split(f.refundToBuyer(), w);
        List<BigDecimal> paid = CaptureRules.split(f.refundMarketplacePaid(), w);
        List<BigDecimal> sellerRefund = CaptureRules.split(f.sellerRefund(), w);
        String cid = client.getId();
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < r.items().size(); i++) {
            ItemLine it = r.items().get(i);
            Line l = new Line();
            l.index = i;
            l.item = it;
            l.itemNumber = it.itemNumber() == null ? "" : it.itemNumber().trim();
            l.variation = it.variation() == null || it.variation().isBlank() ? null : it.variation().trim().replaceAll("\\s+", " ");
            l.qty = it.quantity() == null ? 1 : it.quantity();
            l.unitPrice = it.unitPrice() == null ? ZERO : it.unitPrice().abs().setScale(2, RoundingMode.HALF_UP);
            l.fees = fees.get(i);
            l.ads = ads.get(i);
            l.label = label == null ? null : label.get(i);
            l.postageIn = postage.get(i);
            l.refundToBuyer = refund.get(i);
            l.marketplacePaid = paid.get(i);
            l.sellerRefund = sellerRefund.get(i);
            if (!l.itemNumber.isEmpty()) {
                l.product = mongo.findOne(new Query(Criteria.where("clientId").is(cid)
                        .and("itemNumber").regex("^" + Pattern.quote(l.itemNumber) + "$", "i")
                        .and("sourcingType").ne("stock")), DropshipProduct.class, DropshipDataService.PRODUCTS);
                l.stockItem = items.findByClientIdAndItemNumber(cid, l.itemNumber).orElse(null);
            }
            if (l.product != null) {
                l.dropOrder = mongo.findOne(new Query(Criteria.where("clientId").is(cid).and("orderKey").is(key)
                        .and("lineKey").is(DropshipDataService.lineKey(l.product.getId(), l.variation))), DropshipOrder.class, DropshipDataService.ORDERS);
            }
            if (l.stockItem != null) {
                l.stockOrder = mongo.findOne(new Query(Criteria.where("clientId").is(cid).and("ebayOrderNumber").is(orderNo)
                        .and("itemId").is(l.stockItem.getId()).and("variationKey").is(SalesOrderServiceImpl.variationKey(l.variation))), SalesOrder.class);
            }
            if (l.dropOrder == null && l.stockOrder == null) {
                l.manual = manualMatch(cid, key);
                if (l.manual == null) {
                    l.trash = inTrash(cid, key, orderNo, l.itemNumber);
                }
            }
            lines.add(l);
        }
        return new Page(r, orderNo, key, day, client, f, CaptureRules.check(f), ps, lines);
    }

    /** An order typed in the app with this order number, for a product without an item number (section 19.5). */
    private DropshipOrder manualMatch(String cid, String key) {
        for (DropshipOrder o : mongo.find(new Query(Criteria.where("clientId").is(cid).and("orderKey").is(key)), DropshipOrder.class,
                DropshipDataService.ORDERS)) {
            if ((o.getItemNumber() == null || o.getItemNumber().isBlank()) && o.getCapture() == null) {
                return o;
            }
        }
        return null;
    }

    private TrashItem inTrash(String cid, String key, String orderNo, String itemNo) {
        Query q = new Query(Criteria.where("clientId").is(cid).orOperator(
                Criteria.where("kind").is(TrashItem.DROP_ORDER).and("data.orderKey").is(key),
                Criteria.where("kind").is(TrashItem.STOCK_ORDER).and("data.ebayOrderNumber").is(orderNo)));
        for (TrashItem t : mongo.find(q, TrashItem.class)) {
            Object no = t.getData() == null ? null : t.getData().get("itemNumber");
            if (no == null || no.toString().isBlank() || no.toString().equalsIgnoreCase(itemNo)) {
                return t;
            }
        }
        return null;
    }

    private boolean isIgnored(String cid, String key) {
        return mongo.exists(new Query(Criteria.where("clientId").is(cid).and("orderKey").is(key)), IGNORED_COLLECTION);
    }

    // ================================================================ the panel

    CheckView view(AuthUser me, Page p, String business) {
        Client c = p.client();
        Figures f = p.f();
        List<LineView> lines = new ArrayList<>();
        for (Line l : p.lines()) {
            lines.add(lineView(me, p, l));
        }
        List<String> hints = new ArrayList<>();
        if (p.check() == CaptureRules.Check.MISMATCH) {
            hints.add("Figures don't add up: please check. You can still save; the order is marked for review.");
        } else if (p.check() == CaptureRules.Check.NO_EARNINGS) {
            hints.add("The page's Order earnings line wasn't found, so the figures couldn't be checked.");
        }
        for (String fee : f.unknownFees()) {
            hints.add("New fee type: " + fee + " (counted as marketplace fees).");
        }
        if (c.getSellerType() == SellerType.PRIVATE && f.fees().signum() > 0) {
            hints.add(c.getClientName() + " is set as a private seller, but this order has transaction fees. Check the client's seller type.");
        } else if (c.getSellerType() == SellerType.BUSINESS && f.fees().signum() == 0 && f.subtotal().signum() > 0 && !f.cancelled()) {
            hints.add(c.getClientName() + " is set as a business seller, but this order has no transaction fees. Check the client's seller type.");
        }
        if (f.postageLabel() != null && f.postageLabel().signum() > 0 && f.cancelled()) {
            hints.add("Label " + money(f.postageLabel(), c) + " still charged: void it within the allowed time, then open this order again.");
        }
        String splitNote = null;
        if (p.lines().size() > 1) {
            BigDecimal total = f.sellingCosts();
            if (total.signum() > 0) {
                splitNote = "Fees, ad fees and label (" + money(total, c) + ") split by price between the "
                        + p.lines().size() + " items. You can edit them.";
            }
        }
        BigDecimal rebuilt = CaptureRules.rebuiltEarnings(f);
        return new CheckView(CaptureViews.READY, null, c.getId(), c.getClientName(), c.getClientCurrency(), p.check().name(), rebuilt,
                f.orderEarnings(), p.ps().status(), p.ps().returnOpen(), f.unknownFees(), hints, splitNote, otherClient(business, c, p),
                lines, List.of());
    }

    private LineView lineView(AuthUser me, Page p, Line l) {
        List<String> warnings = new ArrayList<>();
        String title = title(l);
        if (l.dropOrder != null || l.stockOrder != null) {
            boolean dropship = l.dropOrder != null;
            String type = dropship ? CaptureViews.DROPSHIP : CaptureViews.STOCK;
            List<Change> changes = dropship ? diffDrop(p, l, l.dropOrder) : diffStock(p, l, l.stockOrder);
            boolean canEdit = me.can(dropship ? Perm.DROP_EDIT : Perm.STOCK_EDIT);
            String state = changes.isEmpty() ? CaptureViews.SAVED : canEdit ? CaptureViews.CHANGED : CaptureViews.LINE_NOT_ALLOWED;
            if (!changes.isEmpty() && !canEdit) {
                warnings.add("The page has changes, but your role can't change orders. Ask your VA.");
            }
            RefundProposal refund = changes.stream().anyMatch(ch -> CaptureViews.REFUND.equals(ch.kind())) ? refundProposal(p, l) : null;
            if (refund != null && !me.can(dropship ? Perm.DROP_REFUNDS : Perm.STOCK_REFUNDS)) {
                warnings.add("The buyer was refunded, but your role can't record refunds. Ask your VA.");
            }
            String orderId = dropship ? l.dropOrder.getId() : l.stockOrder.getId();
            Long revision = dropship ? l.dropOrder.getRevision() : l.stockOrder.getVersion();
            return new LineView(l.index, l.itemNumber, title, l.variation, l.qty, l.unitPrice, state, type, List.of(type), type,
                    dropship ? "Saved as a dropshipping order" : "Saved as a stock order", orderId, revision,
                    proposed(me, p, l, type), changes, refund, p.f().cancelled() ? cancelledLoss(l) : null, null, null, warnings);
        }
        if (l.manual != null) {
            boolean canEdit = me.can(Perm.DROP_EDIT);
            return new LineView(l.index, l.itemNumber, title, l.variation, l.qty, l.unitPrice,
                    canEdit ? CaptureViews.MATCH_MANUAL : CaptureViews.LINE_NOT_ALLOWED, CaptureViews.DROPSHIP, List.of(CaptureViews.DROPSHIP),
                    CaptureViews.DROPSHIP, "Is this the order you typed on " + (l.manual.getDate() == null ? "an earlier day"
                    : l.manual.getDate().atZone(ZoneOffset.UTC).toLocalDate()) + " (" + l.manual.getItemTitle() + ")?",
                    l.manual.getId(), l.manual.getRevision(), proposed(me, p, l, CaptureViews.DROPSHIP), List.of(), null, null, null,
                    l.manual.getId(), canEdit ? warnings : List.of("Your role can't change orders. Ask your VA."));
        }
        if (l.trash != null) {
            return new LineView(l.index, l.itemNumber, title, l.variation, l.qty, l.unitPrice, CaptureViews.IN_TRASH,
                    TrashItem.DROP_ORDER.equals(l.trash.getKind()) ? CaptureViews.DROPSHIP : CaptureViews.STOCK, List.of(), null,
                    "This order was deleted in the app. Restore it from the Trash, or skip it.", null, null, null, List.of(), null, null,
                    l.trash.getId(), null, warnings);
        }
        List<String> options = new ArrayList<>();
        String reason;
        String suggested;
        if (l.product != null && l.stockItem != null) {
            options.add(CaptureViews.STOCK);
            options.add(CaptureViews.DROPSHIP);
            suggested = unitsInStock(l.stockItem) > 0 ? CaptureViews.STOCK : CaptureViews.DROPSHIP;
            reason = "Item #" + l.itemNumber + " is both a stock item and a dropshipping product. Choose one.";
        } else if (l.stockItem != null) {
            options.add(CaptureViews.STOCK);
            suggested = CaptureViews.STOCK;
            reason = "Matched stock item \"" + l.stockItem.getItemTitle() + "\"";
            if (l.item.availableQuantity() != null && l.item.availableQuantity() > unitsInStock(l.stockItem)) {
                warnings.add("The listing shows " + l.item.availableQuantity() + " available, but only " + unitsInStock(l.stockItem)
                        + " are in stock in the app. Lower the listing quantity to avoid overselling.");
            }
        } else if (l.product != null) {
            options.add(CaptureViews.DROPSHIP);
            suggested = CaptureViews.DROPSHIP;
            reason = "Matched saved product \"" + l.product.getTitle() + "\"";
        } else {
            options.add(CaptureViews.DROPSHIP);
            options.add(CaptureViews.STOCK);
            suggested = null;
            reason = "New item: is it dropshipping or stock? Your answer is remembered for this listing.";
        }
        List<String> allowed = options.stream().filter(t -> me.can(CaptureViews.DROPSHIP.equals(t) ? Perm.DROP_ADD : Perm.STOCK_ADD)).toList();
        String state;
        if (allowed.isEmpty()) {
            state = CaptureViews.LINE_NOT_ALLOWED;
            warnings.add("Your role can't add these orders. Ask your VA.");
        } else {
            state = options.size() == 1 ? CaptureViews.NEW : CaptureViews.NEEDS_CHOICE;
        }
        String type = options.size() == 1 ? options.get(0) : null;
        if (suggested != null && !allowed.contains(suggested)) {
            suggested = allowed.isEmpty() ? null : allowed.get(0);
        }
        String forFigures = type != null ? type : suggested != null ? suggested : CaptureViews.DROPSHIP;
        return new LineView(l.index, l.itemNumber, title, l.variation, l.qty, l.unitPrice, state, type, allowed, suggested, reason,
                null, null, proposed(me, p, l, forFigures), List.of(), null, p.f().cancelled() ? cancelledLoss(l) : null, null, null, warnings);
    }

    /** The order as the page says it should be saved, with defaults where the page shows nothing. */
    Proposed proposed(AuthUser me, Page p, Line l, String type) {
        boolean dropship = CaptureViews.DROPSHIP.equals(type);
        Set<String> fromPage = new LinkedHashSet<>(List.of("itemPrice", "quantity", "shippingCharged", "ebayFees", "adFees", "status", "trackingNumber"));
        BigDecimal shipping;
        if (l.label != null) {
            shipping = l.label;
            fromPage.add("shippingCost");
        } else {
            BigDecimal def = dropship ? (l.product == null ? null : l.product.getDefaultPostage()) : (l.stockItem == null ? null : l.stockItem.getDefaultPostage());
            shipping = def == null ? ZERO : def.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal sale = l.unitPrice.multiply(BigDecimal.valueOf(l.qty)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal vat = ClientSellerSettings.vatOn(p.client(), sale.add(l.postageIn), p.day());
        BigDecimal productCost = null;
        if (dropship && me.can(Perm.DROP_COSTS) && l.product != null && l.product.getLastUnitCost() != null) {
            productCost = l.product.getLastUnitCost().multiply(BigDecimal.valueOf(l.qty)).setScale(2, RoundingMode.HALF_UP);
        }
        String status = p.ps().status();
        if (CaptureRules.REFUNDED.equals(status)) {
            // Saved as where the parcel is; the refund is recorded with its own button.
            status = CaptureRules.textStatus(p.r().statusTexts());
        }
        return new Proposed(l.unitPrice, l.qty, sale, l.postageIn, shipping, l.fees, l.ads, vat, productCost, status, p.ps().returnOpen(),
                TrackingNumber.clean(p.r().trackingNumber()), buyer(p.r()), country(p.r()), fromPage);
    }

    /** What a cancelled order still cost: a label not voided, fees and ad fees not credited (section 11.4). */
    private static BigDecimal cancelledLoss(Line l) {
        return l.fees.add(l.ads).add(l.label == null ? ZERO : l.label);
    }

    private static RefundProposal refundProposal(Page p, Line l) {
        BigDecimal savedFees = l.dropOrder != null ? l.dropOrder.getEbayFees() : l.stockOrder != null ? l.stockOrder.getEbayFees() : null;
        BigDecimal credit = savedFees == null ? ZERO : savedFees.subtract(l.fees).max(ZERO).setScale(2, RoundingMode.HALF_UP);
        return new RefundProposal(CaptureRules.fullRefund(p.f()) ? "FULL" : "PARTIAL", l.sellerRefund, l.marketplacePaid, credit);
    }

    // ================================================================ what changed

    private static Set<String> edited(CaptureInfo c) {
        return c == null || c.getEditedFields() == null ? Set.of() : c.getEditedFields();
    }

    private static boolean differs(BigDecimal a, BigDecimal b) {
        return (a == null ? ZERO : a).compareTo(b == null ? ZERO : b) != 0;
    }

    private static boolean sameTracking(String a, String b) {
        return Objects.equals(TrackingNumber.clean(a), TrackingNumber.clean(b));
    }

    List<Change> diffDrop(Page p, Line l, DropshipOrder o) {
        List<Change> ch = new ArrayList<>();
        Client c = p.client();
        Set<String> edited = edited(o.getCapture());
        String page = p.ps().status();
        String saved = o.getStatus();
        boolean closed = "Refunded".equals(saved) || "Cancelled".equals(saved);
        if (CaptureRules.CANCELLED.equals(page)) {
            if (!"Cancelled".equals(saved)) {
                ch.add(new Change("status", "Status", saved, "Cancelled", CaptureViews.CANCEL));
            } else if (!edited.contains("cancelledLoss") && differs(o.getCancelledLoss(), cancelledLoss(l))) {
                ch.add(new Change("cancelledLoss", "Cancelled loss", money(o.getCancelledLoss(), c), money(cancelledLoss(l), c), CaptureViews.FACT));
            }
            return ch;
        }
        if (CaptureRules.REFUNDED.equals(page)) {
            if (o.getRefund() == null) {
                ch.add(new Change("refund", "Refund", "none", money(l.sellerRefund, c) + " paid by you", CaptureViews.REFUND));
            }
        } else if (!closed && CaptureRules.rank(page) > CaptureRules.rank(saved)) {
            ch.add(new Change("status", "Status", saved, page, CaptureViews.FACT));
        }
        String tracking = TrackingNumber.clean(p.r().trackingNumber());
        if (tracking != null && !tracking.isBlank() && !sameTracking(tracking, o.getTrackingNumber())) {
            ch.add(new Change("trackingNumber", "Tracking", blankDash(o.getTrackingNumber()), tracking, CaptureViews.FACT));
        }
        if (!closed && o.getRefund() == null && !CaptureRules.REFUNDED.equals(page)) {
            // After a refund the fees left are what was really paid: the refund's fee credit records the difference.
            if (!edited.contains("ebayFees") && differs(o.getEbayFees(), l.fees)) {
                ch.add(new Change("ebayFees", "Marketplace fees", money(o.getEbayFees(), c), money(l.fees, c), CaptureViews.FACT));
            }
            if (!edited.contains("adFees") && differs(o.getAdFees(), l.ads)) {
                ch.add(new Change("adFees", "Ad fees", money(o.getAdFees(), c), money(l.ads, c), CaptureViews.FACT));
            }
        }
        if (!closed && l.label != null && !edited.contains("shippingCost") && differs(o.getShippingCost(), l.label)) {
            ch.add(new Change("shippingCost", "Postage label", money(o.getShippingCost(), c), money(l.label, c), CaptureViews.FACT));
        }
        if (!closed && p.ps().returnOpen() && o.getReturnOpenAt() == null) {
            ch.add(new Change("returnOpen", "Return", "none", "open", CaptureViews.FACT));
        }
        return ch;
    }

    List<Change> diffStock(Page p, Line l, SalesOrder o) {
        List<Change> ch = new ArrayList<>();
        Client c = p.client();
        Set<String> edited = edited(o.getCapture());
        String page = p.ps().status();
        OrderStatus saved = o.getStatus() == null ? OrderStatus.PENDING : o.getStatus();
        if (CaptureRules.CANCELLED.equals(page)) {
            if (saved != OrderStatus.CANCELLED) {
                ch.add(new Change("status", "Status", saved.getLabel(), OrderStatus.CANCELLED.getLabel(), CaptureViews.CANCEL));
            } else if (!edited.contains("cancelledLoss") && differs(o.getCancelledLoss(), cancelledLoss(l))) {
                ch.add(new Change("cancelledLoss", "Cancelled loss", money(o.getCancelledLoss(), c), money(cancelledLoss(l), c), CaptureViews.FACT));
            }
            return ch;
        }
        boolean closed = saved.isTerminal();
        if (CaptureRules.REFUNDED.equals(page)) {
            if (o.getRefund() == null && saved != OrderStatus.REFUNDED) {
                ch.add(new Change("refund", "Refund", "none", money(l.sellerRefund, c) + " paid by you", CaptureViews.REFUND));
            }
        } else if (!closed) {
            OrderStatus next = stockStatus(page);
            if (next != null && next.getRank() > saved.getRank() && saved != OrderStatus.RETURN_REQUESTED) {
                ch.add(new Change("status", "Status", saved.getLabel(), next.getLabel(), CaptureViews.FACT));
            }
        }
        String tracking = TrackingNumber.clean(p.r().trackingNumber());
        if (tracking != null && !tracking.isBlank() && !sameTracking(tracking, o.getTrackingNumber())) {
            ch.add(new Change("trackingNumber", "Tracking", blankDash(o.getTrackingNumber()), tracking, CaptureViews.FACT));
        }
        if (!closed && o.getRefund() == null && !CaptureRules.REFUNDED.equals(page)) {
            if (!edited.contains("ebayFees") && differs(o.getEbayFees(), l.fees)) {
                ch.add(new Change("ebayFees", "Marketplace fees", money(o.getEbayFees(), c), money(l.fees, c), CaptureViews.FACT));
            }
            if (!edited.contains("adFees") && differs(o.getAdFees(), l.ads)) {
                ch.add(new Change("adFees", "Ad fees", money(o.getAdFees(), c), money(l.ads, c), CaptureViews.FACT));
            }
        }
        if (!closed && l.label != null && !edited.contains("shippingCost") && differs(o.getShippingCost(), l.label)) {
            ch.add(new Change("shippingCost", "Postage label", money(o.getShippingCost(), c), money(l.label, c), CaptureViews.FACT));
        }
        if (!closed && p.ps().returnOpen() && saved.hasShipped() && saved != OrderStatus.RETURN_REQUESTED) {
            ch.add(new Change("returnOpen", "Return", "none", "open", CaptureViews.FACT));
        }
        return ch;
    }

    private static OrderStatus stockStatus(String page) {
        return switch (page) {
            case CaptureRules.DISPATCHED -> OrderStatus.SHIPPED;
            case CaptureRules.DELIVERED -> OrderStatus.DELIVERED;
            default -> null;
        };
    }

    // ================================================================ save

    public SaveView save(AuthUser me, SaveRequest req) {
        if (req == null || req.reading() == null) {
            throw BusinessException.badRequest("Send the page that was read.");
        }
        CaptureReading r = req.reading();
        validate(r);
        String action = req.action() == null || req.action().isBlank() ? "SAVE" : req.action().trim().toUpperCase(Locale.ROOT);
        String business = business(me);
        if (action.equals("LINK_STORE")) {
            linkStore(me, business, r, req.clientId());
            return new SaveView(List.of(), check(me, r));
        }
        Client client = clientOfStore(business, r.storeUsername());
        if (client == null) {
            throw BusinessException.badRequest("Link this store to a client first.");
        }
        String refusal = refusal(me, client, r);
        if (refusal != null) {
            throw refusal.startsWith("WRONG_CURRENCY:") ? BusinessException.badRequest(refusal.replaceFirst("^WRONG_CURRENCY:", ""))
                    : BusinessException.forbidden(refusal);
        }
        String key = DropshipDataService.orderKey(DropshipDataService.cleanOrderNumber(r.orderNumber()));
        switch (action) {
            case "IGNORE" -> {
                requireAny(me, Perm.DROP_ADD, Perm.STOCK_ADD);
                ignore(me, client, r, key);
                return new SaveView(List.of(), check(me, r));
            }
            case "UNIGNORE" -> {
                requireAny(me, Perm.DROP_ADD, Perm.STOCK_ADD);
                mongo.remove(new Query(Criteria.where("clientId").is(client.getId()).and("orderKey").is(key)), IGNORED_COLLECTION);
                return new SaveView(List.of(), check(me, r));
            }
            case "SAVE" -> {
                // below
            }
            default -> throw BusinessException.badRequest("Unknown action " + action + ".");
        }
        if (isIgnored(client.getId(), key)) {
            throw BusinessException.badRequest("You chose to ignore this order. Stop ignoring it first.");
        }
        if (req.lines() == null || req.lines().isEmpty()) {
            throw BusinessException.badRequest("Nothing to save: choose what to do with the items.");
        }
        Page p = page(client, r);
        List<LineResult> results = new ArrayList<>();
        Set<Integer> done = new LinkedHashSet<>();
        for (LineDecision d : req.lines()) {
            if (d == null || d.index() == null || d.index() < 0 || d.index() >= p.lines().size()) {
                throw BusinessException.badRequest("An item of the order is missing. Open the order again.");
            }
            if (!done.add(d.index())) {
                throw BusinessException.badRequest("An item of the order is listed twice.");
            }
            Line l = p.lines().get(d.index());
            try {
                results.add(apply(me, p, l, d));
            } catch (BusinessException e) {
                results.add(new LineResult(l.index, false, null, null, e.getMessage()));
            }
        }
        return new SaveView(results, check(me, r));
    }

    private LineResult apply(AuthUser me, Page p, Line l, LineDecision d) {
        String act = d.action() == null ? "" : d.action().trim().toUpperCase(Locale.ROOT);
        return switch (act) {
            case "SKIP" -> new LineResult(l.index, true, null, null, "Skipped");
            case "CREATE" -> create(me, p, l, d);
            case "UPDATE" -> update(me, p, l, d);
            case "ATTACH" -> attach(me, p, l, d);
            case "CANCEL" -> cancel(me, p, l, d);
            default -> throw BusinessException.badRequest("Choose what to do with " + title(l) + ".");
        };
    }

    private LineResult create(AuthUser me, Page p, Line l, LineDecision d) {
        if (l.dropOrder != null || l.stockOrder != null) {
            throw BusinessException.conflict(title(l) + " is already saved. Use Update instead.");
        }
        if (l.manual != null) {
            throw BusinessException.conflict("Order " + p.orderNo() + " was typed in the app before. Confirm it's the same order instead.");
        }
        if (l.trash != null) {
            throw BusinessException.conflict("Order " + p.orderNo() + " is in the Trash. Restore it from there instead.");
        }
        String type = typeFor(l, d);
        Perm need = CaptureViews.DROPSHIP.equals(type) ? Perm.DROP_ADD : Perm.STOCK_ADD;
        if (!me.can(need)) {
            throw BusinessException.forbidden("Your role can't add these orders. Ask your VA.");
        }
        return CaptureViews.DROPSHIP.equals(type) ? createDrop(me, p, l, d) : createStock(me, p, l, d);
    }

    /** The type of a new line: fixed by what the item number matched, or the user's choice. */
    private static String typeFor(Line l, LineDecision d) {
        String chosen = d.type() == null ? null : d.type().trim().toUpperCase(Locale.ROOT);
        boolean both = l.product != null && l.stockItem != null;
        boolean none = l.product == null && l.stockItem == null;
        if (both || none) {
            if (!CaptureViews.DROPSHIP.equals(chosen) && !CaptureViews.STOCK.equals(chosen)) {
                throw BusinessException.badRequest("Choose Dropshipping or Stock for " + title(l) + ".");
            }
            return chosen;
        }
        String fixed = l.product != null ? CaptureViews.DROPSHIP : CaptureViews.STOCK;
        if (chosen != null && !chosen.isBlank() && !fixed.equals(chosen)) {
            throw BusinessException.badRequest(title(l) + " is a " + (fixed.equals(CaptureViews.STOCK) ? "stock item" : "dropshipping product")
                    + " in the app, so it's saved as one.");
        }
        return fixed;
    }

    private LineResult createDrop(AuthUser me, Page p, Line l, LineDecision d) {
        Proposed pr = proposed(me, p, l, CaptureViews.DROPSHIP);
        String cid = p.client().getId();
        boolean costs = me.can(Perm.DROP_COSTS);
        BigDecimal productCost = costs ? (d.productCost() != null ? amount(d.productCost(), "The item cost") : pr.productCost()) : null;
        BigDecimal unitCost = costs && d.productCost() != null && l.qty > 0
                ? productCost.divide(BigDecimal.valueOf(l.qty), 2, RoundingMode.HALF_UP) : null;
        BigDecimal shipping = pick(d.shippingCost(), pr.shippingCost(), "Postage");
        BigDecimal fees = pick(d.ebayFees(), pr.ebayFees(), "Marketplace fees");
        BigDecimal ads = pick(d.adFees(), pr.adFees(), "Ad fees");
        BigDecimal vat = pick(d.vat(), pr.vat(), "VAT");
        boolean cancelled = p.f().cancelled();
        BigDecimal loss = cancelled ? pick(d.cancelledLoss(), cancelledLoss(l), "The cancelled order's loss") : ZERO;
        String status = cancelled ? "Cancelled" : pr.status();
        OrderSaved saved = null;
        String title = title(l);
        for (int attempt = 0; attempt < 2 && saved == null; attempt++) {
            ProductInput newProduct = l.product == null ? new ProductInput(attempt == 0 ? cut(title, 120) : cut(title, 100) + " (" + l.itemNumber + ")",
                    l.itemNumber, "", null, null) : null;
            OrderInput in = new OrderInput(l.product == null ? null : l.product.getId(), newProduct, instant(p.day()), p.orderNo(), l.unitPrice, l.qty,
                    pr.shippingCharged(), shipping, fees, ZERO, productCost, unitCost, cut(pr.buyer(), 80), pr.trackingNumber(), pr.country(),
                    status, "", "", "", "", "", null, ads, vat, loss, l.variation);
            try {
                saved = drop.createOrder(cid, in, me.id());
            } catch (BusinessException e) {
                // A new listing whose title another product already uses: keep both apart by the item number.
                if (attempt > 0 || l.product != null || e.getCode() != 409 || !e.getMessage().contains("already called")) {
                    throw e;
                }
            }
        }
        DropshipOrder o = saved.order();
        CaptureInfo info = info(me, p, l, null, edits(d, pr, cancelled ? cancelledLoss(l) : null));
        drop.recordCapture(cid, o.getId(), info, p.ps().returnOpen() ? Instant.now() : null, null);
        return new LineResult(l.index, true, o.getId(), CaptureViews.DROPSHIP, "Saved as a dropshipping order"
                + (saved.productCreated() ? " (new product \"" + saved.product().getTitle() + "\")" : ""));
    }

    private LineResult createStock(AuthUser me, Page p, Line l, LineDecision d) {
        Client client = p.client();
        Item item = l.stockItem;
        if (item == null) {
            if (!me.can(Perm.ITEMS)) {
                throw BusinessException.forbidden("Item #" + l.itemNumber + " isn't a stock item yet, and your role can't add items. Ask your VA.");
            }
            if (l.itemNumber.isEmpty()) {
                throw BusinessException.badRequest("This item has no item number on the page, so it can't become a stock item.");
            }
            AddItemReqParam ni = new AddItemReqParam();
            ni.setClientId(client.getId());
            ni.setItemTitle(cut(title(l), 120));
            ni.setItemNumber(l.itemNumber);
            ni.setCurrencyType(client.getClientCurrency());
            itemService.createItem(ZONE, ni);
            item = items.findByClientIdAndItemNumber(client.getId(), l.itemNumber)
                    .orElseThrow(() -> BusinessException.conflict("The new stock item couldn't be found. Try again."));
        }
        Proposed pr = proposed(me, p, l, CaptureViews.STOCK);
        boolean cancelled = p.f().cancelled();
        AddOrderReqParam o = new AddOrderReqParam();
        o.setClientId(client.getId());
        o.setItemId(item.getId());
        o.setEbayOrderNumber(p.orderNo());
        o.setBuyerName(cut(pr.buyer(), 120));
        o.setTrackingNumber(pr.trackingNumber());
        o.setQuantity(l.qty);
        o.setSalePrice(pr.salePrice());
        o.setEbayFees(pick(d.ebayFees(), pr.ebayFees(), "Marketplace fees"));
        o.setShippingCost(pick(d.shippingCost(), pr.shippingCost(), "Postage"));
        o.setOtherCharges(ZERO);
        o.setAdFees(pick(d.adFees(), pr.adFees(), "Ad fees"));
        o.setVat(pick(d.vat(), pr.vat(), "VAT"));
        o.setCurrencyType(client.getClientCurrency());
        o.setOrderDate(p.day().atTime(12, 0));
        OrderStatus start = cancelled ? OrderStatus.PENDING : stockStatus(pr.status());
        o.setStatus(start == null ? OrderStatus.PENDING : start);
        o.setItemVariation(l.variation);
        CommonView created = sales.createOrder(ZONE, o);
        SalesOrder so = (SalesOrder) created.getData();
        if (cancelled) {
            sales.updateOrderStatus(ZONE, so.getId(), new UpdateOrderStatusReqParam(OrderStatus.CANCELLED, "Cancelled on the marketplace"));
        } else if (p.ps().returnOpen() && o.getStatus().hasShipped()) {
            sales.updateOrderStatus(ZONE, so.getId(), new UpdateOrderStatusReqParam(OrderStatus.RETURN_REQUESTED, "Buyer started a return"));
        }
        BigDecimal loss = cancelled ? pick(d.cancelledLoss(), cancelledLoss(l), "The cancelled order's loss") : null;
        recordStock(so.getId(), info(me, p, l, null, edits(d, pr, cancelled ? cancelledLoss(l) : null)), loss);
        return new LineResult(l.index, true, so.getId(), CaptureViews.STOCK, created.getMessage());
    }

    private LineResult update(AuthUser me, Page p, Line l, LineDecision d) {
        if (l.dropOrder == null && l.stockOrder == null) {
            throw BusinessException.badRequest(title(l) + " isn't saved yet. Save it first.");
        }
        return l.dropOrder != null ? updateDrop(me, p, l, d, l.dropOrder) : updateStock(me, p, l, d, l.stockOrder);
    }

    private LineResult updateDrop(AuthUser me, Page p, Line l, LineDecision d, DropshipOrder o) {
        if (!me.can(Perm.DROP_EDIT)) {
            throw BusinessException.forbidden("Your role can't change orders. Ask your VA.");
        }
        checkRevision(d.revision(), o.getRevision());
        List<Change> facts = diffDrop(p, l, o).stream().filter(c -> CaptureViews.FACT.equals(c.kind())).toList();
        Proposed pr = proposed(me, p, l, CaptureViews.DROPSHIP);
        String status = o.getStatus();
        String tracking = o.getTrackingNumber();
        BigDecimal fees = o.getEbayFees();
        BigDecimal ads = o.getAdFees();
        BigDecimal shipping = o.getShippingCost();
        BigDecimal loss = null;
        boolean returnOpen = false;
        for (Change c : facts) {
            switch (c.field()) {
                case "status" -> status = c.to();
                case "trackingNumber" -> tracking = c.to();
                case "ebayFees" -> fees = l.fees;
                case "adFees" -> ads = l.ads;
                case "shippingCost" -> shipping = l.label;
                case "cancelledLoss" -> loss = cancelledLoss(l);
                case "returnOpen" -> returnOpen = true;
                default -> {
                }
            }
        }
        // What the user typed in the panel wins, and is remembered as theirs.
        if (d.ebayFees() != null) {
            fees = amount(d.ebayFees(), "Marketplace fees");
        }
        if (d.adFees() != null) {
            ads = amount(d.adFees(), "Ad fees");
        }
        if (d.shippingCost() != null) {
            shipping = amount(d.shippingCost(), "Postage");
        }
        if (d.cancelledLoss() != null) {
            loss = amount(d.cancelledLoss(), "The cancelled order's loss");
        }
        BigDecimal productCost = me.can(Perm.DROP_COSTS) && d.productCost() != null ? amount(d.productCost(), "The item cost") : o.getProductCost();
        boolean fieldsChanged = !Objects.equals(status, o.getStatus()) || !sameTracking(tracking, o.getTrackingNumber())
                || differs(fees, o.getEbayFees()) || differs(ads, o.getAdFees()) || differs(shipping, o.getShippingCost())
                || differs(productCost, o.getProductCost()) || d.vat() != null;
        String cid = p.client().getId();
        if (fieldsChanged && !"Cancelled".equals(o.getStatus())) {
            OrderInput in = new OrderInput(o.getItemId(), null, o.getDate(), o.getOrderNumber(), o.getItemPrice(), o.getQuantity(),
                    o.getShippingCharged(), shipping, fees, o.getOtherCharges(), productCost, null, o.getBuyer(), tracking, o.getCountry(),
                    status, o.getNotes(), o.getSupplierName(), o.getSupplierEmail(), o.getSupplierPhone(), o.getSupplierLink(), o.getRevision(),
                    ads, d.vat() == null ? null : amount(d.vat(), "VAT"), null, null);
            drop.updateOrder(cid, o.getId(), in, me.id());
        }
        CaptureInfo info = info(me, p, l, o.getCapture(), edits(d, pr, CaptureRules.CANCELLED.equals(p.ps().status()) ? cancelledLoss(l) : null));
        drop.recordCapture(cid, o.getId(), info, returnOpen ? Instant.now() : null, loss);
        if (returnOpen) {
            activity.record(cid, ActivityService.DROPSHIP, "STATUS", "Order " + o.getOrderNumber() + ": the buyer started a return", o.getId());
        }
        return new LineResult(l.index, true, o.getId(), CaptureViews.DROPSHIP,
                facts.isEmpty() && !fieldsChanged && loss == null ? "Already up to date" : "Updated from the page");
    }

    private LineResult updateStock(AuthUser me, Page p, Line l, LineDecision d, SalesOrder o) {
        if (!me.can(Perm.STOCK_EDIT)) {
            throw BusinessException.forbidden("Your role can't change orders. Ask your VA.");
        }
        checkRevision(d.revision(), o.getVersion());
        List<Change> facts = diffStock(p, l, o).stream().filter(c -> CaptureViews.FACT.equals(c.kind())).toList();
        Proposed pr = proposed(me, p, l, CaptureViews.STOCK);
        OrderStatus next = null;
        String tracking = o.getTrackingNumber();
        BigDecimal fees = o.getEbayFees();
        BigDecimal ads = o.getAdFees();
        BigDecimal shipping = o.getShippingCost();
        BigDecimal loss = null;
        boolean returnOpen = false;
        for (Change c : facts) {
            switch (c.field()) {
                case "status" -> next = stockStatus(p.ps().status());
                case "trackingNumber" -> tracking = c.to();
                case "ebayFees" -> fees = l.fees;
                case "adFees" -> ads = l.ads;
                case "shippingCost" -> shipping = l.label;
                case "cancelledLoss" -> loss = cancelledLoss(l);
                case "returnOpen" -> returnOpen = true;
                default -> {
                }
            }
        }
        if (d.ebayFees() != null) {
            fees = amount(d.ebayFees(), "Marketplace fees");
        }
        if (d.adFees() != null) {
            ads = amount(d.adFees(), "Ad fees");
        }
        if (d.shippingCost() != null) {
            shipping = amount(d.shippingCost(), "Postage");
        }
        if (d.cancelledLoss() != null) {
            loss = amount(d.cancelledLoss(), "The cancelled order's loss");
        }
        boolean fieldsChanged = !sameTracking(tracking, o.getTrackingNumber()) || differs(fees, o.getEbayFees()) || differs(ads, o.getAdFees())
                || differs(shipping, o.getShippingCost()) || d.vat() != null;
        if (fieldsChanged && o.isActive()) {
            AddOrderReqParam req = new AddOrderReqParam();
            req.setEbayOrderNumber(o.getEbayOrderNumber());
            req.setBuyerName(o.getBuyerName());
            req.setTrackingNumber(tracking == null ? "" : tracking);
            req.setQuantity(o.getQuantity());
            req.setSalePrice(o.getSalePrice());
            req.setEbayFees(fees);
            req.setShippingCost(shipping);
            req.setOtherCharges(o.getOtherCharges());
            req.setAdFees(ads);
            req.setVat(d.vat() == null ? null : amount(d.vat(), "VAT"));
            req.setCurrencyType(o.getCurrencyType());
            req.setNotes(o.getNotes());
            sales.updateOrder(ZONE, o.getId(), req);
        } else if (!sameTracking(tracking, o.getTrackingNumber())) {
            // A closed order still takes a tracking number.
            AddOrderReqParam req = new AddOrderReqParam();
            req.setTrackingNumber(tracking == null ? "" : tracking);
            req.setNotes(o.getNotes());
            sales.updateOrder(ZONE, o.getId(), req);
        }
        if (next != null) {
            sales.updateOrderStatus(ZONE, o.getId(), new UpdateOrderStatusReqParam(next, "From the order page"));
        }
        if (returnOpen) {
            sales.updateOrderStatus(ZONE, o.getId(), new UpdateOrderStatusReqParam(OrderStatus.RETURN_REQUESTED, "Buyer started a return"));
        }
        recordStock(o.getId(), info(me, p, l, o.getCapture(), edits(d, pr, CaptureRules.CANCELLED.equals(p.ps().status()) ? cancelledLoss(l) : null)), loss);
        return new LineResult(l.index, true, o.getId(), CaptureViews.STOCK,
                facts.isEmpty() && !fieldsChanged && loss == null ? "Already up to date" : "Updated from the page");
    }

    /** An order typed before with no item number: give its product the page's item number, then update it. */
    private LineResult attach(AuthUser me, Page p, Line l, LineDecision d) {
        if (l.manual == null) {
            throw BusinessException.badRequest("There is no earlier order to match " + title(l) + " with.");
        }
        if (!me.can(Perm.DROP_EDIT)) {
            throw BusinessException.forbidden("Your role can't change orders. Ask your VA.");
        }
        String cid = p.client().getId();
        DropshipOrder o = l.manual;
        if (!l.itemNumber.isEmpty()) {
            if (l.stockItem != null) {
                throw BusinessException.conflict("Item #" + l.itemNumber + " is a stock item, so the typed dropshipping order can't take it.");
            }
            if (l.product != null && !l.product.getId().equals(o.getItemId())) {
                throw BusinessException.conflict("Item #" + l.itemNumber + " already belongs to product \"" + l.product.getTitle()
                        + "\". Change the typed order's product in the app instead.");
            }
            DropshipProduct prod = mongo.findOne(new Query(Criteria.where("_id").is(o.getItemId()).and("clientId").is(cid)), DropshipProduct.class,
                    DropshipDataService.PRODUCTS);
            if (prod != null && (prod.getItemNumber() == null || prod.getItemNumber().isBlank())) {
                drop.updateProduct(cid, prod.getId(), new ProductInput(prod.getTitle(), l.itemNumber, prod.getAliexpressUrl(), prod.getRevision(), null), me.id());
            }
        }
        // Read it again: it now matches the page like any saved order.
        l.manual = null;
        l.dropOrder = mongo.findOne(new Query(Criteria.where("_id").is(o.getId()).and("clientId").is(cid)), DropshipOrder.class, DropshipDataService.ORDERS);
        if (l.dropOrder == null) {
            throw BusinessException.notFound("The typed order was deleted meanwhile.");
        }
        l.product = mongo.findOne(new Query(Criteria.where("_id").is(o.getItemId())), DropshipProduct.class, DropshipDataService.PRODUCTS);
        LineResult r = updateDrop(me, p, l, new LineDecision(d.index(), "UPDATE", null, null, d.productCost(), d.shippingCost(),
                d.ebayFees(), d.adFees(), d.vat(), d.cancelledLoss()), l.dropOrder);
        return new LineResult(r.index(), r.ok(), r.orderId(), r.type(), "Matched with the order typed before. " + r.message());
    }

    private LineResult cancel(AuthUser me, Page p, Line l, LineDecision d) {
        if (!p.f().cancelled()) {
            throw BusinessException.badRequest("The page doesn't show this order as cancelled.");
        }
        BigDecimal loss = pick(d.cancelledLoss(), cancelledLoss(l), "The cancelled order's loss");
        String cid = p.client().getId();
        if (l.dropOrder != null) {
            if (!me.can(Perm.DROP_EDIT)) {
                throw BusinessException.forbidden("Your role can't change orders. Ask your VA.");
            }
            checkRevision(d.revision(), l.dropOrder.getRevision());
            drop.setStatus(cid, l.dropOrder.getId(), "Cancelled", me.id());
            drop.recordCapture(cid, l.dropOrder.getId(), info(me, p, l, l.dropOrder.getCapture(),
                    edits(d, proposed(me, p, l, CaptureViews.DROPSHIP), cancelledLoss(l))), null, loss);
            return new LineResult(l.index, true, l.dropOrder.getId(), CaptureViews.DROPSHIP, "Cancelled. Loss kept: " + money(loss, p.client()));
        }
        if (l.stockOrder != null) {
            if (!me.can(Perm.STOCK_EDIT)) {
                throw BusinessException.forbidden("Your role can't change orders. Ask your VA.");
            }
            checkRevision(d.revision(), l.stockOrder.getVersion());
            if (l.stockOrder.getStatus() != OrderStatus.CANCELLED) {
                sales.updateOrderStatus(ZONE, l.stockOrder.getId(), new UpdateOrderStatusReqParam(OrderStatus.CANCELLED, "Cancelled on the marketplace"));
            }
            recordStock(l.stockOrder.getId(), info(me, p, l, l.stockOrder.getCapture(),
                    edits(d, proposed(me, p, l, CaptureViews.STOCK), cancelledLoss(l))), loss);
            return new LineResult(l.index, true, l.stockOrder.getId(), CaptureViews.STOCK, "Cancelled. Units not posted are back in stock. Loss kept: "
                    + money(loss, p.client()));
        }
        throw BusinessException.badRequest(title(l) + " isn't saved yet. Save it first (it's saved as cancelled).");
    }

    private void recordStock(String orderId, CaptureInfo info, BigDecimal cancelledLoss) {
        Update u = new Update().set("capture", info).inc("version", 1);
        if (cancelledLoss != null) {
            u.set("cancelledLoss", cancelledLoss);
        }
        mongo.updateFirst(new Query(Criteria.where("_id").is(orderId)), u, SalesOrder.class);
    }

    // ================================================================ stores and ignoring

    private void linkStore(AuthUser me, String business, CaptureReading r, String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Choose the client this store belongs to.");
        }
        Client c = clients.findById(clientId.trim()).orElseThrow(() -> BusinessException.notFound("This client doesn't exist any more."));
        if (c.getUserId() == null || !c.getUserId().equals(business) || !me.seesClient(c.getId())) {
            throw BusinessException.forbidden("You don't have access to this client. Ask your VA.");
        }
        requireAny(me, Perm.DROP_ADD, Perm.STOCK_ADD, Perm.CLIENT_SETTINGS);
        String username = ClientStores.usernameOf(r.storeUsername());
        Client already = clientOfStore(business, username);
        if (already != null) {
            throw BusinessException.conflict("Store " + username + " is already linked to " + already.getClientName() + ".");
        }
        StoreSite site = site(r);
        String cur = c.getClientCurrency() == null ? "" : c.getClientCurrency().trim().toUpperCase(Locale.ROOT);
        if (!cur.isEmpty() && !cur.equals(site.currency)) {
            throw BusinessException.badRequest("This is a " + site + " store (" + site.currency + "), but " + c.getClientName() + " uses " + cur
                    + ". Its orders couldn't be saved there.");
        }
        List<ClientStore> list = new ArrayList<>(c.getStores() == null ? List.of() : c.getStores());
        list.add(new ClientStore(username, site, null));
        ClientStores.Result cleaned = ClientStores.clean(list, c.getStores());
        if (cleaned.error() != null) {
            throw BusinessException.badRequest(cleaned.error());
        }
        mongo.updateFirst(new Query(Criteria.where("_id").is(c.getId())), new Update().set("stores", cleaned.stores()), Client.class);
        activity.record(c.getId(), ActivityService.CLIENTS, "CHANGED", "Linked store " + username + " (" + site + ") to " + c.getClientName()
                + " from the extension", c.getId());
    }

    private void ignore(AuthUser me, Client client, CaptureReading r, String key) {
        if (isIgnored(client.getId(), key)) {
            return;
        }
        CaptureIgnore i = new CaptureIgnore();
        i.setClientId(client.getId());
        i.setOrderKey(key);
        i.setOrderNumber(DropshipDataService.cleanOrderNumber(r.orderNumber()));
        i.setIgnoredAt(Instant.now());
        i.setIgnoredBy(me.id());
        try {
            mongo.insert(i, IGNORED_COLLECTION);
        } catch (org.springframework.dao.DuplicateKeyException ignored) {
            // ignored at the same moment by someone else
        }
    }

    /** The VA's client that sells from this store, or null. */
    Client clientOfStore(String business, String storeUsername) {
        String username = ClientStores.usernameOf(storeUsername);
        if (business == null || username.isBlank()) {
            return null;
        }
        return mongo.findOne(new Query(Criteria.where("userId").is(business)
                .and("stores.username").regex("^" + Pattern.quote(username) + "$", "i")), Client.class);
    }

    private List<ClientOption> linkOptions(AuthUser me, String business) {
        if (!me.can(Perm.DROP_ADD) && !me.can(Perm.STOCK_ADD) && !me.can(Perm.CLIENT_SETTINGS)) {
            return List.of();
        }
        return clients.findByUserId(business).stream().filter(c -> me.seesClient(c.getId()))
                .map(c -> new ClientOption(c.getId(), c.getClientName(), c.getClientCurrency()))
                .sorted((a, b) -> String.valueOf(a.name()).compareToIgnoreCase(String.valueOf(b.name()))).toList();
    }

    /** Another of the VA's clients that already has this order number: probably a wrong store link. */
    private String otherClient(String business, Client c, Page p) {
        for (Client other : clients.findByUserId(business)) {
            if (other.getId() == null || other.getId().equals(c.getId())) {
                continue;
            }
            boolean has = mongo.exists(new Query(Criteria.where("clientId").is(other.getId()).and("orderKey").is(p.orderKey())), DropshipDataService.ORDERS)
                    || mongo.exists(new Query(Criteria.where("clientId").is(other.getId()).and("ebayOrderNumber").is(p.orderNo())), SalesOrder.class);
            if (has) {
                return "Order " + p.orderNo() + " is already saved under " + other.getClientName() + ". Wrong store link?";
            }
        }
        return null;
    }

    // ================================================================ helpers

    private static String business(AuthUser me) {
        if (me == null) {
            throw BusinessException.forbidden("Please sign in.");
        }
        return me.member() ? me.vaId() : me.id();
    }

    private static void requireAny(AuthUser me, Perm... perms) {
        for (Perm p : perms) {
            if (me.can(p)) {
                return;
            }
        }
        throw BusinessException.forbidden("Your role can't do this. Ask your VA.");
    }

    private static void checkRevision(Long seen, Long now) {
        if (seen != null && !seen.equals(now == null ? 0L : now)) {
            throw BusinessException.conflict("This order was changed in the app after the page was read. Open the order again.");
        }
    }

    /** Builds the order's capture record, keeping what an earlier save knew (first saved, the user's own edits). */
    private CaptureInfo info(AuthUser me, Page p, Line l, CaptureInfo before, Set<String> newEdits) {
        CaptureInfo i = new CaptureInfo();
        i.setSite(site(p.r()).name());
        i.setStoreUsername(ClientStores.usernameOf(p.r().storeUsername()));
        Instant now = Instant.now();
        i.setFirstSavedAt(before == null || before.getFirstSavedAt() == null ? now : before.getFirstSavedAt());
        i.setFirstSavedBy(before == null || before.getFirstSavedBy() == null ? me.id() : before.getFirstSavedBy());
        i.setLastCheckedAt(now);
        CaptureFacts facts = new CaptureFacts();
        facts.setStatus(p.ps().status());
        facts.setTrackingNumber(TrackingNumber.clean(p.r().trackingNumber()));
        facts.setFees(l.fees);
        facts.setAdFees(l.ads);
        facts.setPostageLabel(l.label);
        facts.setRefundToBuyer(l.refundToBuyer);
        facts.setRefundMarketplacePaid(l.marketplacePaid);
        facts.setCancelled(p.f().cancelled());
        facts.setReturnOpen(p.ps().returnOpen());
        i.setLastSeen(facts);
        Set<String> fromPage = new LinkedHashSet<>(List.of("itemPrice", "quantity", "shippingCharged", "ebayFees", "adFees", "status", "trackingNumber"));
        if (l.label != null) {
            fromPage.add("shippingCost");
        }
        i.setFromPage(fromPage);
        Set<String> edited = new LinkedHashSet<>(edited(before));
        edited.addAll(newEdits);
        i.setEditedFields(edited);
        i.setNeedsReview(p.check() == CaptureRules.Check.MISMATCH || before != null && before.isNeedsReview() && p.check() != CaptureRules.Check.OK);
        i.setUnknownFees(new ArrayList<>(p.f().unknownFees()));
        return i;
    }

    /** The amounts the user changed in the panel (different from the proposal). */
    private static Set<String> edits(LineDecision d, Proposed pr, BigDecimal proposedLoss) {
        Set<String> out = new LinkedHashSet<>();
        if (d.productCost() != null && differs(d.productCost(), pr.productCost())) {
            out.add("productCost");
        }
        if (d.shippingCost() != null && differs(d.shippingCost(), pr.shippingCost())) {
            out.add("shippingCost");
        }
        if (d.ebayFees() != null && differs(d.ebayFees(), pr.ebayFees())) {
            out.add("ebayFees");
        }
        if (d.adFees() != null && differs(d.adFees(), pr.adFees())) {
            out.add("adFees");
        }
        if (d.vat() != null && differs(d.vat(), pr.vat())) {
            out.add("vat");
        }
        if (d.cancelledLoss() != null && proposedLoss != null && differs(d.cancelledLoss(), proposedLoss)) {
            out.add("cancelledLoss");
        }
        return out;
    }

    private static BigDecimal pick(BigDecimal typed, BigDecimal proposed, String label) {
        return typed != null ? amount(typed, label) : proposed == null ? ZERO : proposed;
    }

    private static BigDecimal amount(BigDecimal v, String label) {
        if (v == null) {
            return ZERO;
        }
        if (v.signum() < 0) {
            throw BusinessException.badRequest(label + " can't be negative.");
        }
        if (v.compareTo(MAX_MONEY) > 0) {
            throw BusinessException.badRequest(label + " looks too high. Check it.");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private long unitsInStock(Item item) {
        long n = 0;
        for (StockBatch b : mongo.find(new Query(Criteria.where("itemId").is(item.getId())), StockBatch.class)) {
            n += b.getQtyRemaining() == null ? 0 : Math.max(0, b.getQtyRemaining());
        }
        return n;
    }

    private static Instant instant(LocalDate day) {
        // Noon UTC: the same calendar day in every time zone the VAs work in.
        return day.atTime(12, 0).toInstant(ZoneOffset.UTC);
    }

    private static String title(Line l) {
        String t = l.item.title() == null ? "" : l.item.title().trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) {
            t = l.itemNumber.isEmpty() ? "Item " + (l.index + 1) : "Item #" + l.itemNumber;
        }
        return t;
    }

    private static String buyer(CaptureReading r) {
        String name = r.buyerName() == null ? "" : r.buyerName().trim().replaceAll("\\s+", " ");
        String user = r.buyerUsername() == null ? "" : r.buyerUsername().trim();
        if (!user.isEmpty() && !name.equalsIgnoreCase(user)) {
            return name.isEmpty() ? user : name + " (" + user + ")";
        }
        return name;
    }

    private static String country(CaptureReading r) {
        return r.country() == null ? "" : cut(r.country().trim(), 60);
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max).trim() : s;
    }

    private static String blankDash(String s) {
        return s == null || s.isBlank() ? "none" : s;
    }

    private static StoreSite site(CaptureReading r) {
        String s = r.site() == null ? "" : r.site().trim().toUpperCase(Locale.ROOT);
        return switch (s) {
            case "US", "COM", "EBAY.COM" -> StoreSite.US;
            default -> StoreSite.UK;
        };
    }

    private static String currencyOf(CaptureReading r) {
        String c = r.currency() == null ? "" : r.currency().trim().toUpperCase(Locale.ROOT);
        return c.isEmpty() ? site(r).currency : c;
    }

    private static String money(BigDecimal v, Client c) {
        return ActivityService.money(v == null ? ZERO : v, c == null ? null : c.getClientCurrency());
    }

    /** The reading is checked before anything else: it comes from a page, so sizes are capped. */
    // ================================================================ orders list marks

    static final int MAX_KNOWN = 200;

    /** The order numbers shown on one page of the Seller Hub orders list, for the "in app / not in app" marks. */
    public record KnownRequest(String site, String storeUsername, List<String> orderNumbers) {
    }

    /**
     * state: READY, STORE_NOT_LINKED or NOT_ALLOWED. orders: each order number as sent → IN_APP, IGNORED or NOT_IN_APP.
     * Nothing but whether the order exists is answered (no figures).
     */
    public record KnownView(String state, String message, String clientName, java.util.Map<String, String> orders) {
    }

    public KnownView known(AuthUser me, KnownRequest req) {
        if (req == null || req.storeUsername() == null || req.storeUsername().isBlank()) {
            throw BusinessException.badRequest("The store username wasn't found on the page.");
        }
        List<String> numbers = req.orderNumbers() == null ? List.of() : req.orderNumbers();
        if (numbers.size() > MAX_KNOWN) {
            throw BusinessException.badRequest("Too many orders on one page (at most " + MAX_KNOWN + ").");
        }
        String business = business(me);
        Client client = clientOfStore(business, req.storeUsername());
        if (client == null) {
            return new KnownView(CaptureViews.STORE_NOT_LINKED, "Store " + ClientStores.usernameOf(req.storeUsername())
                    + " isn't linked to a client yet. Open an order to link it.", null, java.util.Map.of());
        }
        if (!me.seesClient(client.getId()) || !me.can(Perm.DROP_VIEW) && !me.can(Perm.STOCK_VIEW)) {
            return new KnownView(CaptureViews.NOT_ALLOWED, "This store's client isn't given to you.", null, java.util.Map.of());
        }
        java.util.Map<String, String> byKey = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> cleanByKey = new java.util.HashMap<>();
        for (String n : numbers) {
            String clean = DropshipDataService.cleanOrderNumber(n);
            if (clean.isEmpty() || clean.length() > DropshipDataService.MAX_ORDER_NUMBER) {
                continue;
            }
            String key = DropshipDataService.orderKey(clean);
            byKey.put(key, "NOT_IN_APP");
            cleanByKey.put(key, clean);
        }
        String cid = client.getId();
        if (!byKey.isEmpty()) {
            for (DropshipOrder o : mongo.find(new Query(Criteria.where("clientId").is(cid).and("orderKey").in(byKey.keySet())),
                    DropshipOrder.class, DropshipDataService.ORDERS)) {
                byKey.put(o.getOrderKey(), "IN_APP");
            }
            for (SalesOrder o : mongo.find(new Query(Criteria.where("clientId").is(cid).and("ebayOrderNumber").in(cleanByKey.values())),
                    SalesOrder.class)) {
                byKey.put(DropshipDataService.orderKey(o.getEbayOrderNumber()), "IN_APP");
            }
            for (CaptureIgnore i : mongo.find(new Query(Criteria.where("clientId").is(cid).and("orderKey").in(byKey.keySet())),
                    CaptureIgnore.class, IGNORED_COLLECTION)) {
                if (!"IN_APP".equals(byKey.get(i.getOrderKey()))) {
                    byKey.put(i.getOrderKey(), "IGNORED");
                }
            }
        }
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (String n : numbers) {
            String clean = DropshipDataService.cleanOrderNumber(n);
            String state = clean.isEmpty() ? null : byKey.get(DropshipDataService.orderKey(clean));
            if (state != null) {
                out.put(n, state);
            }
        }
        return new KnownView(CaptureViews.READY, null, client.getClientName(), out);
    }

    static void validate(CaptureReading r) {
        if (r == null) {
            throw BusinessException.badRequest("Send the page that was read.");
        }
        if (r.storeUsername() == null || r.storeUsername().isBlank()) {
            throw BusinessException.badRequest("The store username wasn't found on the page.");
        }
        String no = DropshipDataService.cleanOrderNumber(r.orderNumber());
        if (no.isEmpty() || no.length() > DropshipDataService.MAX_ORDER_NUMBER) {
            throw BusinessException.badRequest("The order number wasn't found on the page.");
        }
        if (r.items() == null || r.items().isEmpty()) {
            throw BusinessException.badRequest("No items were found on the page.");
        }
        if (r.items().size() > MAX_ITEMS) {
            throw BusinessException.badRequest("This order has more than " + MAX_ITEMS + " items. Add it in the app instead.");
        }
        if (r.money() != null && r.money().size() > MAX_LINES) {
            throw BusinessException.badRequest("The page has too many money lines. Add this order in the app instead.");
        }
        for (ItemLine i : r.items()) {
            if (i == null) {
                throw BusinessException.badRequest("An item of the order couldn't be read.");
            }
            if (i.quantity() != null && (i.quantity() < 1 || i.quantity() > DropshipDataService.MAX_QTY)) {
                throw BusinessException.badRequest("An item's quantity couldn't be read.");
            }
            if (i.unitPrice() != null && i.unitPrice().abs().compareTo(MAX_MONEY) > 0) {
                throw BusinessException.badRequest("An item's price looks wrong.");
            }
            if (i.itemNumber() != null && i.itemNumber().trim().length() > DropshipDataService.MAX_ITEM_NUMBER) {
                throw BusinessException.badRequest("An item number is too long.");
            }
            if (i.title() != null && i.title().length() > 500) {
                throw BusinessException.badRequest("An item title is too long.");
            }
        }
        if (r.money() != null) {
            for (CaptureReading.MoneyLine m : r.money()) {
                if (m != null && m.amount() != null && m.amount().abs().compareTo(MAX_MONEY) > 0) {
                    throw BusinessException.badRequest("An amount on the page looks wrong.");
                }
                if (m != null && m.name() != null && m.name().length() > 120) {
                    throw BusinessException.badRequest("A money line's name is too long.");
                }
            }
        }
        for (List<String> texts : java.util.Arrays.asList(r.statusTexts(), r.banners())) {
            if (texts != null && (texts.size() > 30 || texts.stream().anyMatch(t -> t != null && t.length() > 300))) {
                throw BusinessException.badRequest("The page's status texts are too long.");
            }
        }
    }
}
