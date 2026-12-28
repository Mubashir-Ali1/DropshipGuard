package org.example.Service.capture;

import org.example.Service.ItemService;
import org.example.Service.SalesOrderService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.capture.CaptureReading.ItemLine;
import org.example.Service.capture.CaptureReading.MoneyLine;
import org.example.Service.capture.CaptureViews.CheckView;
import org.example.Service.capture.CaptureViews.LineView;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.team.ActivityService;
import org.example.common.BusinessException;
import org.example.config.access.Perm;
import org.example.entity.CaptureIgnore;
import org.example.entity.CaptureInfo;
import org.example.entity.Client;
import org.example.entity.ClientStore;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProduct;
import org.example.entity.SalesOrder;
import org.example.enums.StoreSite;
import org.example.enums.VatMode;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.example.Service.capture.CaptureReading.BUYER_PAID;
import static org.example.Service.capture.CaptureReading.COLLECTED;
import static org.example.Service.capture.CaptureReading.EARNED;
import static org.example.Service.capture.CaptureReading.SELLING_COSTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What the panel shows for an order page: client, routing, splitting, what changed, and role limits (design 9-11). */
class CaptureServiceTest {

    private static final AuthUser ANNA = new AuthUser("va-anna", "Anna", "a@x", "VA", false, false);
    /** Can look at and add dropshipping orders, not see their costs, not change them. */
    private static final AuthUser OMAR = new AuthUser("m-omar", "Omar", "om@x", "MEMBER", false, false, "va-anna",
            EnumSet.of(Perm.DROP_VIEW, Perm.DROP_ADD), null);
    /** Looks at orders only, and was given no clients. */
    private static final AuthUser SARA = new AuthUser("m-sara", "Sara", "s@x", "MEMBER", false, false, "va-anna",
            EnumSet.of(Perm.DROP_VIEW, Perm.STOCK_VIEW), Set.of());

    private MongoTemplate mongo;
    private ClientRepository clients;
    private CaptureService capture;
    private Client client;

    @BeforeEach
    void setUp() {
        mongo = mock(MongoTemplate.class);
        clients = mock(ClientRepository.class);
        capture = new CaptureService(mongo, clients, mock(ItemRepository.class), mock(DropshipDataService.class),
                mock(SalesOrderService.class), mock(ItemService.class), mock(ActivityService.class));
        client = new Client();
        client.setId("c1");
        client.setUserId("va-anna");
        client.setClientName("Brightway");
        client.setClientCurrency("GBP");
        client.setStores(new ArrayList<>(List.of(new ClientStore("bright_store", StoreSite.UK, null))));
        when(mongo.findOne(any(Query.class), eq(Client.class))).thenReturn(client);
        when(clients.findByUserId("va-anna")).thenReturn(List.of(client));
    }

    private static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    private static MoneyLine l(String box, String name, String amount) {
        return new MoneyLine(box, name, m(amount));
    }

    /** Design 5.4: an order with a marketplace label and an ad fee. */
    private static List<MoneyLine> labelAndAdFee() {
        return List.of(l(BUYER_PAID, "Subtotal", "11.50"), l(BUYER_PAID, "Buyer Protection fee", "0.90"), l(BUYER_PAID, "Order total", "12.40"),
                l(COLLECTED, "Buyer Protection fee", "0.90"), l(EARNED, "Order total", "12.40"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Postage label", "-3.38"), l(SELLING_COSTS, "Ad fee general", "-1.66"),
                l(EARNED, "Order earnings", "6.46"));
    }

    private static CaptureReading reading(List<ItemLine> items, List<MoneyLine> money, List<String> status, String tracking) {
        return new CaptureReading("UK", "Bright_Store", "12-34567-89012", LocalDate.of(2026, 12, 20), "Jo Buyer", "jo_b", "United Kingdom",
                "GBP", items, money, status, List.of(), tracking);
    }

    private static ItemLine item(String no, String title, String price) {
        return new ItemLine(no, title, null, 1, m(price), null);
    }

    private DropshipProduct product(String no) {
        DropshipProduct p = new DropshipProduct();
        p.setId("p1");
        p.setClientId("c1");
        p.setTitle("Desk lamp");
        p.setItemNumber(no);
        p.setLastUnitCost(m("2.50"));
        when(mongo.findOne(any(Query.class), eq(DropshipProduct.class), eq(DropshipDataService.PRODUCTS))).thenReturn(p);
        return p;
    }

    private DropshipOrder savedOrder(String status) {
        DropshipOrder o = new DropshipOrder();
        o.setId("o1");
        o.setClientId("c1");
        o.setOrderNumber("12-34567-89012");
        o.setItemId("p1");
        o.setStatus(status);
        o.setEbayFees(m("0.00"));
        o.setAdFees(m("1.66"));
        o.setShippingCost(m("3.38"));
        o.setRevision(4L);
        when(mongo.findOne(any(Query.class), eq(DropshipOrder.class), eq(DropshipDataService.ORDERS))).thenReturn(o);
        return o;
    }

    // ---------------------------------------------------------------- which client

    @Test
    void aStoreNotLinkedYetOffersTheClients() {
        when(mongo.findOne(any(Query.class), eq(Client.class))).thenReturn(null);
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null));
        assertEquals(CaptureViews.STORE_NOT_LINKED, v.state());
        assertEquals(1, v.linkTo().size());
        assertEquals("Brightway", v.linkTo().get(0).name());
    }

    @Test
    void aMemberNotGivenTheClientIsRefused() {
        CheckView v = capture.check(SARA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null));
        assertEquals(CaptureViews.NOT_ALLOWED, v.state());
        assertTrue(v.lines().isEmpty());
    }

    @Test
    void anOrderInAnotherCurrencyIsRefused() {
        client.setClientCurrency("USD");
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null));
        assertEquals(CaptureViews.WRONG_CURRENCY, v.state());
    }

    @Test
    void anIgnoredOrderSaysSo() {
        when(mongo.exists(any(Query.class), eq(CaptureService.IGNORED_COLLECTION))).thenReturn(true);
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null));
        assertEquals(CaptureViews.IGNORED, v.state());
    }

    // ---------------------------------------------------------------- new orders

    @Test
    void aNewItemAsksDropshipOrStockAndProposesThePageFigures() {
        client.setVatMode(VatMode.STANDARD);
        client.setVatFrom(LocalDate.of(2026, 1, 1));
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of("Paid"), null));
        assertEquals(CaptureViews.READY, v.state());
        assertEquals("OK", v.check());
        LineView line = v.lines().get(0);
        assertEquals(CaptureViews.NEEDS_CHOICE, line.state());
        assertEquals(List.of(CaptureViews.DROPSHIP, CaptureViews.STOCK), line.allowedTypes());
        assertNull(line.suggestedType());
        assertEquals(m("3.38"), line.proposed().shippingCost());
        assertTrue(line.proposed().fromPage().contains("shippingCost"));
        assertEquals(m("1.66"), line.proposed().adFees());
        assertEquals(m("0.00"), line.proposed().ebayFees());
        // VAT on the sale: 11.50 / 6
        assertEquals(m("1.92"), line.proposed().vat());
        assertEquals(CaptureRules.PENDING, line.proposed().status());
        assertEquals("Jo Buyer (jo_b)", line.proposed().buyer());
    }

    @Test
    void noVatBeforeTheClientRegistered() {
        client.setVatMode(VatMode.STANDARD);
        client.setVatFrom(LocalDate.of(2027, 1, 1));
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null));
        assertEquals(m("0.00"), v.lines().get(0).proposed().vat());
    }

    @Test
    void aSavedProductIsDropshipWithItsCostOnlyForThoseWhoSeeCosts() {
        product("111");
        List<ItemLine> two = List.of(new ItemLine("111", "Lamp", null, 2, m("5.75"), null));
        LineView va = capture.check(ANNA, reading(two, labelAndAdFee(), List.of(), null)).lines().get(0);
        assertEquals(CaptureViews.NEW, va.state());
        assertEquals(CaptureViews.DROPSHIP, va.type());
        assertEquals(m("5.00"), va.proposed().productCost());

        LineView member = capture.check(OMAR, reading(two, labelAndAdFee(), List.of(), null)).lines().get(0);
        assertEquals(CaptureViews.NEW, member.state());
        assertNull(member.proposed().productCost());
    }

    @Test
    void withoutALabelLineTheDefaultPostageIsUsed() {
        product("111").setDefaultPostage(m("2.10"));
        List<MoneyLine> noLabel = List.of(l(BUYER_PAID, "Subtotal", "5.60"), l(BUYER_PAID, "Order total", "5.60"), l(EARNED, "Order total", "5.60"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Ad fee general", "-0.67"), l(EARNED, "Order earnings", "4.93"));
        LineView line = capture.check(ANNA, reading(List.of(item("111", "Lamp", "5.60")), noLabel, List.of(), null)).lines().get(0);
        assertEquals(m("2.10"), line.proposed().shippingCost());
        assertTrue(!line.proposed().fromPage().contains("shippingCost"));
    }

    @Test
    void aRoleThatCantAddOrdersSeesTheLineButCantSaveIt() {
        AuthUser viewer = new AuthUser("m-v", "V", "v@x", "MEMBER", false, false, "va-anna", EnumSet.of(Perm.DROP_VIEW), null);
        LineView line = capture.check(viewer, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null)).lines().get(0);
        assertEquals(CaptureViews.LINE_NOT_ALLOWED, line.state());
        assertTrue(line.allowedTypes().isEmpty());
        assertTrue(!line.warnings().isEmpty());
    }

    @Test
    void severalItemsShareTheCostsByPrice() {
        List<MoneyLine> money = List.of(l(BUYER_PAID, "Subtotal", "10.00"), l(BUYER_PAID, "Order total", "10.00"), l(EARNED, "Order total", "10.00"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Postage label", "-3.00"), l(EARNED, "Order earnings", "7.00"));
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "6.00"), item("222", "Shade", "4.00")), money, List.of(), null));
        assertEquals(m("1.80"), v.lines().get(0).proposed().shippingCost());
        assertEquals(m("1.20"), v.lines().get(1).proposed().shippingCost());
        assertNotNull(v.splitNote());
    }

    // ---------------------------------------------------------------- saved orders

    @Test
    void aSavedOrderShowsWhatThePageChanged() {
        product("111");
        DropshipOrder o = savedOrder("Pending");
        o.setAdFees(null);
        LineView line = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of("Dispatched"), "AB123456789GB"))
                .lines().get(0);
        assertEquals(CaptureViews.CHANGED, line.state());
        assertEquals("o1", line.orderId());
        assertEquals(4L, line.revision());
        assertEquals(List.of("status", "trackingNumber", "adFees"), line.changes().stream().map(CaptureViews.Change::field).toList());
    }

    @Test
    void theStatusOnlyMovesForward() {
        product("111");
        savedOrder("Delivered");
        LineView line = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of("Dispatched"), null))
                .lines().get(0);
        assertEquals(CaptureViews.SAVED, line.state());
        assertTrue(line.changes().isEmpty());
    }

    @Test
    void anAmountTheUserChangedIsNotOverwritten() {
        product("111");
        DropshipOrder o = savedOrder("Pending");
        o.setAdFees(m("1.00"));
        CaptureInfo info = new CaptureInfo();
        info.setEditedFields(Set.of("adFees"));
        o.setCapture(info);
        LineView line = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null)).lines().get(0);
        assertEquals(CaptureViews.SAVED, line.state());
    }

    @Test
    void aMemberWhoCantEditSeesTheChangesButCantSaveThem() {
        product("111");
        savedOrder("Pending");
        LineView line = capture.check(OMAR, reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of("Dispatched"), null))
                .lines().get(0);
        assertEquals(CaptureViews.LINE_NOT_ALLOWED, line.state());
        assertEquals(1, line.changes().size());
    }

    @Test
    void aCancelledPageProposesCancellingWithTheLoss() {
        product("111");
        savedOrder("Ordered");
        List<MoneyLine> cancelled = List.of(l(BUYER_PAID, "Subtotal", "11.50"), l(BUYER_PAID, "Order cancelled", "-12.40"),
                l(BUYER_PAID, "Order total", "0.00"), l(COLLECTED, "Buyer Protection fee", "0.90"), l(EARNED, "Refund (eBay paid)", "0.90"),
                l(SELLING_COSTS, "Ad fee general", "0.00"), l(SELLING_COSTS, "Postage label", "-3.38"), l(EARNED, "Order earnings", "-3.38"));
        CheckView v = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), cancelled, List.of("Order complete"), null));
        LineView line = v.lines().get(0);
        assertEquals(CaptureRules.CANCELLED, v.pageStatus());
        assertEquals(CaptureViews.CHANGED, line.state());
        assertEquals(CaptureViews.CANCEL, line.changes().get(0).kind());
        assertEquals(m("3.38"), line.cancelledLoss());
        assertTrue(v.hints().stream().anyMatch(h -> h.contains("void")));
    }

    @Test
    void aRefundedPageProposesTheRefund() {
        product("111");
        savedOrder("Delivered");
        List<MoneyLine> refunded = List.of(l(BUYER_PAID, "Subtotal", "11.50"), l(BUYER_PAID, "Refund", "-12.40"), l(BUYER_PAID, "Order total", "0.00"),
                l(COLLECTED, "Buyer Protection fee", "0.90"), l(EARNED, "Refund (eBay paid)", "0.90"),
                l(SELLING_COSTS, "Transaction fees", "0.00"), l(SELLING_COSTS, "Postage label", "-3.38"), l(EARNED, "Order earnings", "-14.88"));
        LineView line = capture.check(ANNA, reading(List.of(item("111", "Lamp", "11.50")), refunded, List.of("Delivered"), null)).lines().get(0);
        assertTrue(line.changes().stream().anyMatch(c -> CaptureViews.REFUND.equals(c.kind())));
        assertNotNull(line.refund());
    }

    // ---------------------------------------------------------------- what is sent

    @Test
    void aPageThatCantBeReadIsRefused() {
        assertThrows(BusinessException.class, () -> CaptureService.validate(reading(List.of(), labelAndAdFee(), List.of(), null)));
        assertThrows(BusinessException.class, () -> CaptureService.validate(new CaptureReading("UK", "s", " ", null, null, null, null, "GBP",
                List.of(item("1", "x", "1.00")), List.of(), List.of(), List.of(), null)));
        assertThrows(BusinessException.class, () -> CaptureService.validate(reading(
                List.of(new ItemLine("1", "x", null, 0, m("1.00"), null)), labelAndAdFee(), List.of(), null)));
        List<ItemLine> many = new ArrayList<>();
        for (int i = 0; i <= CaptureService.MAX_ITEMS; i++) {
            many.add(item(String.valueOf(i), "x", "1.00"));
        }
        assertThrows(BusinessException.class, () -> CaptureService.validate(reading(many, labelAndAdFee(), List.of(), null)));
    }

    @Test
    void savingNeedsAChoiceForEachItem() {
        CaptureService.SaveRequest none = new CaptureService.SaveRequest(
                reading(List.of(item("111", "Lamp", "11.50")), labelAndAdFee(), List.of(), null), "SAVE", null, List.of());
        assertThrows(BusinessException.class, () -> capture.save(ANNA, none));
    }

    // ---------------------------------------------------------------- orders list marks

    @Test
    void theOrdersListMarksWhichOrdersAreInTheApp() {
        DropshipOrder d = new DropshipOrder();
        d.setOrderKey(DropshipDataService.orderKey("11-11111-11111"));
        when(mongo.find(any(Query.class), eq(DropshipOrder.class), eq(DropshipDataService.ORDERS))).thenReturn(List.of(d));
        SalesOrder s = new SalesOrder();
        s.setEbayOrderNumber("22-22222-22222");
        when(mongo.find(any(Query.class), eq(SalesOrder.class))).thenReturn(List.of(s));
        CaptureIgnore i = new CaptureIgnore();
        i.setOrderKey(DropshipDataService.orderKey("33-33333-33333"));
        when(mongo.find(any(Query.class), eq(CaptureIgnore.class), eq(CaptureService.IGNORED_COLLECTION))).thenReturn(List.of(i));
        CaptureService.KnownView v = capture.known(ANNA, new CaptureService.KnownRequest("UK", "Bright_Store",
                List.of("11-11111-11111", "22-22222-22222", "33-33333-33333", "44-44444-44444")));
        assertEquals(CaptureViews.READY, v.state());
        assertEquals("Brightway", v.clientName());
        assertEquals("IN_APP", v.orders().get("11-11111-11111"));
        assertEquals("IN_APP", v.orders().get("22-22222-22222"));
        assertEquals("IGNORED", v.orders().get("33-33333-33333"));
        assertEquals("NOT_IN_APP", v.orders().get("44-44444-44444"));
    }

    @Test
    void theOrdersListOfAnUnlinkedOrHiddenStoreShowsNoMarks() {
        assertEquals(CaptureViews.NOT_ALLOWED, capture.known(SARA, new CaptureService.KnownRequest("UK", "bright_store", List.of("11-11111-11111"))).state());
        when(mongo.findOne(any(Query.class), eq(Client.class))).thenReturn(null);
        CaptureService.KnownView v = capture.known(ANNA, new CaptureService.KnownRequest("UK", "other", List.of("11-11111-11111")));
        assertEquals(CaptureViews.STORE_NOT_LINKED, v.state());
        assertTrue(v.orders().isEmpty());
    }
}
