package org.example.config.access;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.today.AddedTodayService;
import org.example.bean.response.ClientDetailView;
import org.example.bean.response.OrdersDashboardView;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.entity.Client;
import org.example.entity.DropshipOrder;
import org.example.entity.SalesOrder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Numbers a team member's role doesn't include go out empty; VAs, the owner and members allowed to see them get them. */
class HiddenFieldsModuleTest {

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule()).registerModule(new HiddenFieldsModule());

    private static final AuthUser VA = new AuthUser("va-anna", "Anna", "a@x", "VA", false, false);
    private static final AuthUser OWNER = new AuthUser("o1", "Owner", "o@x", "OWNER", true, false);

    private static AuthUser member(Perm... perms) {
        Set<Perm> set = perms.length == 0 ? EnumSet.noneOf(Perm.class) : EnumSet.of(perms[0], perms);
        return new AuthUser("m-sara", "Sara", "s@x", "MEMBER", false, false, "va-anna", set);
    }

    private static void signedIn(AuthUser user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (user != null) {
            request.setAttribute(AuthInterceptor.ATTR, user);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static JsonNode json(Object o) throws Exception {
        return JSON.readTree(JSON.writeValueAsString(o));
    }

    private static Client client() {
        Client c = new Client();
        c.setId("c1");
        c.setClientName("Bob's shop");
        c.setClientEmail("bob@shop.test");
        c.setClientPhone("0123");
        c.setClientProfitShare(40);
        c.setProfitFormula("salePrice - costOfGoods");
        c.setRoiTarget(30);
        return c;
    }

    @Test
    void aMemberWithoutTheRightsSeesNoContactShareOrFormula() throws Exception {
        signedIn(member(Perm.DROP_VIEW));
        JsonNode c = json(client());
        assertTrue(c.get("clientEmail").isNull());
        assertTrue(c.get("clientPhone").isNull());
        assertTrue(c.get("clientProfitShare").isNull(), "an int goes out as null too");
        assertTrue(c.get("profitFormula").isNull());
        assertEquals("Bob's shop", c.get("clientName").asText());
        assertEquals(30, c.get("roiTarget").asInt());
    }

    @Test
    void eachRightShowsItsOwnFields() throws Exception {
        signedIn(member(Perm.DROP_VIEW, Perm.CLIENT_CONTACT));
        JsonNode c = json(client());
        assertEquals("bob@shop.test", c.get("clientEmail").asText());
        assertTrue(c.get("clientProfitShare").isNull());

        signedIn(member(Perm.DROP_VIEW, Perm.SEE_AGREEMENT, Perm.SEE_PROFIT));
        c = json(client());
        assertEquals(40, c.get("clientProfitShare").asInt());
        assertTrue(c.get("clientEmail").isNull());
        assertTrue(c.get("profitFormula").isNull());
    }

    @Test
    void vasOwnersAndNoRequestSeeEverything() throws Exception {
        for (AuthUser u : new AuthUser[]{VA, OWNER, null}) {
            signedIn(u);
            JsonNode c = json(client());
            assertEquals("bob@shop.test", c.get("clientEmail").asText());
            assertEquals(40, c.get("clientProfitShare").asInt());
            assertEquals("salePrice - costOfGoods", c.get("profitFormula").asText());
        }
        clear();
        assertEquals(40, json(client()).get("clientProfitShare").asInt(), "no request at all (jobs, e-mails)");
    }

    @Test
    void costsAndProfitAreSeparate() throws Exception {
        SalesOrder o = new SalesOrder();
        o.setSalePrice(new BigDecimal("20.00"));
        o.setCostOfGoods(new BigDecimal("8.00"));
        o.setNetProfit(new BigDecimal("7.50"));

        signedIn(member(Perm.STOCK_VIEW, Perm.SEE_PROFIT));
        JsonNode j = json(o);
        assertEquals(20.0, j.get("salePrice").asDouble());
        assertTrue(j.get("costOfGoods").isNull());
        assertEquals(7.5, j.get("netProfit").asDouble());

        signedIn(member(Perm.STOCK_VIEW, Perm.DROP_COSTS));
        assertTrue(json(o).get("costOfGoods").isNull(), "dropshipping costs don't open stock costs");

        signedIn(member(Perm.STOCK_VIEW, Perm.STOCK_COSTS));
        j = json(o);
        assertEquals(8.0, j.get("costOfGoods").asDouble());
        assertTrue(j.get("netProfit").isNull());
    }

    @Test
    void nestedViewsListsAndWrappersAreCovered() throws Exception {
        ClientDetailView d = new ClientDetailView();
        d.setEmail("bob@shop.test");
        d.setVaSharePct(60);
        d.setLossProducts(List.of(new ClientDetailView.Product()));
        ClientDetailView.Part part = new ClientDetailView.Part();
        part.setSales(new BigDecimal("100"));
        part.setProfit(new BigDecimal("30"));
        d.setStock(part);
        CommonView wrapped = new CommonView(200, "ok", d);

        signedIn(member(Perm.STOCK_VIEW));
        JsonNode j = json(wrapped).get("data");
        assertTrue(j.get("email").isNull());
        assertTrue(j.get("vaSharePct").isNull());
        assertTrue(j.get("lossProducts").isArray(), "a hidden list goes out empty, not null");
        assertEquals(0, j.get("lossProducts").size());
        assertEquals(100, j.get("stock").get("sales").asInt());
        assertTrue(j.get("stock").get("profit").isNull());

        signedIn(VA);
        j = json(wrapped).get("data");
        assertEquals(60, j.get("vaSharePct").asInt());
        assertEquals(1, j.get("lossProducts").size());
        assertEquals(30, j.get("stock").get("profit").asInt());
    }

    @Test
    void roiNeedsBothProfitAndCosts() throws Exception {
        OrdersDashboardView.Kpis k = new OrdersDashboardView.Kpis();
        k.setNetProfit(new BigDecimal("10"));
        k.setRoiCost(new BigDecimal("40"));
        k.setRoi(new BigDecimal("25"));
        signedIn(member(Perm.STOCK_VIEW, Perm.SEE_PROFIT));
        JsonNode j = json(k);
        assertEquals(10, j.get("netProfit").asInt());
        assertTrue(j.get("roi").isNull());
        assertTrue(j.get("roiCost").isNull());
        signedIn(member(Perm.STOCK_VIEW, Perm.SEE_PROFIT, Perm.STOCK_COSTS));
        assertEquals(25, json(k).get("roi").asInt());
    }

    @Test
    void recordsAndTheServerWorkedOutDropshipProfit() throws Exception {
        DropshipOrder o = new DropshipOrder();
        o.setItemPrice(new BigDecimal("15"));
        o.setProductCost(new BigDecimal("6"));
        o.setProfit(new BigDecimal("5"));
        AddedTodayService.Entry e = new AddedTodayService.Entry("dropship", "o1", "c1", "Bob", "USD", "123", "p1", "Mug", 1,
                new BigDecimal("15"), new BigDecimal("5"), false, "Pending", 0, Instant.now(), o);

        signedIn(member(Perm.DROP_VIEW, Perm.DROP_ADD, Perm.SEE_PROFIT));
        JsonNode j = json(e);
        assertEquals(5, j.get("profit").asInt());
        assertTrue(j.get("order").get("productCost").isNull());
        assertEquals(5, j.get("order").get("profit").asInt());

        signedIn(member(Perm.DROP_VIEW, Perm.DROP_ADD, Perm.DROP_COSTS));
        j = json(e);
        assertEquals(6, j.get("order").get("productCost").asInt(), "dropshipping costs show the item cost");

        signedIn(member(Perm.DROP_VIEW, Perm.DROP_ADD));
        j = json(e);
        assertTrue(j.get("profit").isNull(), "a record component is hidden too");
        assertTrue(j.get("order").get("profit").isNull());
        assertFalse(j.get("order").get("itemPrice").isNull());
    }

    @Test
    void hiddenNeedsAMemberAndAMissingPermission() {
        assertFalse(HiddenFieldsModule.hidden(null, Perm.SEE_COSTS));
        assertFalse(HiddenFieldsModule.hidden(VA, Perm.SEE_COSTS));
        assertFalse(HiddenFieldsModule.hidden(OWNER, Perm.SEE_COSTS));
        assertTrue(HiddenFieldsModule.hidden(member(Perm.SEE_PROFIT), Perm.SEE_PROFIT, Perm.SEE_COSTS));
        // Figures mixing both kinds of cost need both.
        assertTrue(HiddenFieldsModule.hidden(member(Perm.SEE_PROFIT, Perm.DROP_COSTS), Perm.SEE_COSTS));
        assertTrue(HiddenFieldsModule.hidden(member(Perm.SEE_PROFIT, Perm.STOCK_COSTS), Perm.SEE_COSTS));
        assertFalse(HiddenFieldsModule.hidden(member(Perm.SEE_PROFIT, Perm.DROP_COSTS, Perm.STOCK_COSTS), Perm.SEE_PROFIT, Perm.SEE_COSTS));
    }
}
