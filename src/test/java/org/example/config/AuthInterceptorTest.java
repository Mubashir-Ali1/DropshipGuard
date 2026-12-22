package org.example.config;

import org.example.Service.auth.AuthService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.AuthException;
import org.example.config.access.Access.Kind;
import org.example.config.access.AccessService;
import org.example.config.access.Perm;
import org.example.controller.ClientController;
import org.example.controller.DropshipController;
import org.example.controller.AuthController;
import org.example.controller.DropshipDataController;
import org.example.controller.ItemController;
import org.example.controller.OrderController;
import org.example.controller.PriceTrackerController;
import org.example.controller.PurchaseOrderController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthInterceptorTest {

    private static final String BASE = "/ecom/api/v1";
    private static final AuthUser OWNER = new AuthUser("o1", "Owner", "o@x", "OWNER", true, false);
    private static final AuthUser ANNA = new AuthUser("va-anna", "Anna", "a@x", "VA", false, false);
    /** A team member whose role can look at orders (and nothing else). */
    private static final AuthUser SARA = new AuthUser("m-sara", "Sara", "s@x", "MEMBER", false, false, "va-anna",
            EnumSet.of(Perm.DROP_VIEW, Perm.STOCK_VIEW));
    /** A team member who may only add dropshipping orders. */
    private static final AuthUser OMAR = new AuthUser("m-omar", "Omar", "om@x", "MEMBER", false, false, "va-anna",
            EnumSet.of(Perm.DROP_VIEW, Perm.DROP_ADD));
    /** A team member with no permissions at all. */
    private static final AuthUser NOBODY = new AuthUser("m-none", "None", "n@x", "MEMBER", false, false, "va-anna", EnumSet.noneOf(Perm.class));

    private AuthService auth;
    private AccessService access;
    private AuthInterceptor interceptor;

    /** A controller someone forgot to mark. */
    @RestController
    static class Unmarked {
        @GetMapping("/x")
        public String x() {
            return "x";
        }
    }

    @BeforeEach
    void setUp() {
        auth = mock(AuthService.class);
        access = mock(AccessService.class);
        interceptor = new AuthInterceptor(auth, access);
        when(auth.authenticate("owner-token")).thenReturn(OWNER);
        when(auth.authenticate("anna-token")).thenReturn(ANNA);
        when(auth.authenticate("sara-token")).thenReturn(SARA);
        when(auth.authenticate("omar-token")).thenReturn(OMAR);
        when(auth.authenticate("none-token")).thenReturn(NOBODY);
        when(auth.authenticate(null)).thenThrow(AuthException.unauthorized("Please sign in."));
    }

    private static HandlerMethod handler(Class<?> type, String method) {
        Method m = Arrays.stream(type.getDeclaredMethods()).filter(x -> x.getName().equals(method)).findFirst().orElseThrow();
        return new HandlerMethod(mock(type), m);
    }

    private static MockHttpServletRequest req(String method, String path, String token) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, BASE + path);
        if (token != null) {
            r.addHeader("Authorization", "Bearer " + token);
        }
        return r;
    }

    private boolean run(MockHttpServletRequest r, Object handler) {
        return interceptor.preHandle(r, new MockHttpServletResponse(), handler);
    }

    private int refused(MockHttpServletRequest r, Object handler) {
        return assertThrows(AuthException.class, () -> run(r, handler)).getStatus();
    }

    @Test
    void signInIsOpen() {
        assertTrue(run(req("POST", "/auth/login", null), handler(AuthController.class, "login")));
        verify(auth, never()).authenticate(any());
    }

    @Test
    void everythingElseNeedsASignIn() {
        assertEquals(401, refused(req("GET", "/order/get-by-id", null), handler(OrderController.class, "getOrderById")));
        // Not a controller method (an unknown path): still needs a sign-in.
        assertEquals(401, refused(req("GET", "/nothing-here", null), new Object()));
    }

    @Test
    void anEndpointWithoutARuleIsRefused() {
        assertEquals(403, refused(req("GET", "/x", "owner-token"), handler(Unmarked.class, "x")));
    }

    @Test
    void ownerOnlyEndpoints() {
        assertEquals(403, refused(req("GET", "/item/get-all", "anna-token"), handler(ItemController.class, "getAllItems")));
        assertTrue(run(req("GET", "/item/get-all", "owner-token"), handler(ItemController.class, "getAllItems")));
        assertEquals(403, refused(req("GET", "/auth/users", "anna-token"), handler(AuthController.class, "users")));
    }

    @Test
    void recordIdsInTheQueryAreChecked() {
        MockHttpServletRequest r = req("PUT", "/order/update", "anna-token");
        r.setParameter("orderId", "so-1");
        run(r, handler(OrderController.class, "updateOrder"));
        verify(access).check(ANNA, Kind.SALES_ORDER, "so-1");

        MockHttpServletRequest p = req("GET", "/purchase-order/get-by-id", "anna-token");
        p.setParameter("id", "po-1");
        run(p, handler(PurchaseOrderController.class, "getById"));
        verify(access).check(ANNA, Kind.PURCHASE_ORDER, "po-1");
    }

    @Test
    void recordIdsInThePathAreChecked() {
        MockHttpServletRequest r = req("DELETE", "/dropship/price-tracker/t-1", "anna-token");
        r.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "t-1"));
        r.setParameter("clientId", "c-anna");
        run(r, handler(PriceTrackerController.class, "delete"));
        verify(access).check(ANNA, Kind.TRACKER, "t-1");
        verify(access).check(ANNA, Kind.CLIENT, "c-anna");

        MockHttpServletRequest d = req("DELETE", "/dropship/orders/d-1", "anna-token");
        d.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", "d-1"));
        run(d, handler(DropshipDataController.class, "deleteOrder"));
        verify(access).check(ANNA, Kind.DROPSHIP_ORDER, "d-1");
    }

    @Test
    void aRefusalFromTheCheckStopsTheCall() {
        doThrow(AuthException.forbidden("no")).when(access).check(eq(ANNA), eq(Kind.SALES_ORDER), anyString());
        MockHttpServletRequest r = req("DELETE", "/order/delete", "anna-token");
        r.setParameter("orderId", "so-ben");
        assertEquals(403, refused(r, handler(OrderController.class, "deleteOrder")));
    }

    @Test
    void anotherUsersIdIsRefused() {
        MockHttpServletRequest r = req("GET", "/stock/overview", "anna-token");
        r.setParameter("userId", "va-ben");
        assertEquals(403, refused(r, handler(org.example.controller.StockController.class, "overview")));
    }

    @Test
    void onlyTheHeadOfATeamManagesIt() {
        assertTrue(run(req("GET", "/team/members", "anna-token"), handler(org.example.controller.TeamController.class, "list")));
        assertTrue(run(req("GET", "/team/members", "owner-token"), handler(org.example.controller.TeamController.class, "list")));
        assertEquals(403, refused(req("GET", "/team/members", "sara-token"), handler(org.example.controller.TeamController.class, "list")));
        assertEquals(403, refused(req("POST", "/team/members", "sara-token"), handler(org.example.controller.TeamController.class, "add")));
    }

    @Test
    void aTeamMembersClientReferencesAreChecked() {
        MockHttpServletRequest r = req("GET", "/order/get-by-id", "sara-token");
        r.setParameter("orderId", "so-1");
        run(r, handler(OrderController.class, "getOrderById"));
        verify(access).check(SARA, Kind.SALES_ORDER, "so-1");
    }

    @Test
    void theOwnerSkipsTheRecordChecks() {
        MockHttpServletRequest r = req("PUT", "/order/update", "owner-token");
        r.setParameter("orderId", "so-1");
        run(r, handler(OrderController.class, "updateOrder"));
        verify(access, never()).check(any(), any(), any());
    }

    @Test
    void aTemporaryPasswordOnlyAllowsChangingIt() {
        when(auth.authenticate("temp-token")).thenReturn(new AuthUser("va-t", "T", "t@x", "VA", false, true));
        assertEquals(403, refused(req("GET", "/order/get-by-id", "temp-token"), handler(OrderController.class, "getOrderById")));
        assertTrue(run(req("POST", "/auth/change-password", "temp-token"), handler(AuthController.class, "changePassword")));
    }

    // ================================================================ team member roles

    @Test
    void aMemberNeedsTheirRoleToAllowTheCall() {
        MockHttpServletRequest r = req("DELETE", "/order/delete", "sara-token");
        r.setParameter("orderId", "so-1");
        AuthException e = assertThrows(AuthException.class, () -> run(r, handler(OrderController.class, "deleteOrder")));
        assertEquals(403, e.getStatus());
        assertTrue(e.getMessage().contains("“Stock › Delete orders”"), e.getMessage());
        // Refused before any record is looked up.
        verify(access, never()).check(any(), any(), any());
    }

    @Test
    void aMemberWithThePermissionGoesOnToTheClientCheck() {
        MockHttpServletRequest r = req("GET", "/order/get-by-id", "sara-token");
        r.setParameter("orderId", "so-1");
        assertTrue(run(r, handler(OrderController.class, "getOrderById")));
        verify(access).check(SARA, Kind.SALES_ORDER, "so-1");
    }

    @Test
    void anyOneOfTheNeededPermissionsIsEnough() {
        // The AliExpress lookup is for adding / editing orders, saved products or the price tracker.
        assertTrue(run(req("GET", "/dropship/aliexpress/product", "omar-token"), handler(DropshipController.class, "lookup")));
        AuthException e = assertThrows(AuthException.class,
                () -> run(req("GET", "/dropship/aliexpress/product", "sara-token"), handler(DropshipController.class, "lookup")));
        assertTrue(e.getMessage().contains(" or “Dropshipping › Price tracker”"), e.getMessage());
    }

    @Test
    void everyMemberMayUseTheirOwnThings() {
        assertTrue(run(req("GET", "/auth/me", "none-token"), handler(AuthController.class, "me")));
        assertTrue(run(req("GET", "/client/all", "none-token"), handler(ClientController.class, "getAllClients")));
        assertEquals(403, refused(req("GET", "/dropship/data", "none-token"), handler(DropshipDataController.class, "get")));
    }

    @Test
    void addingOrDeletingClientsIsForTheVaOnly() {
        assertEquals(403, refused(req("POST", "/client/create", "omar-token"), handler(ClientController.class, "createClient")));
        assertEquals(403, refused(req("DELETE", "/client/delete", "omar-token"), handler(ClientController.class, "deleteClient")));
    }

    @Test
    void rolesNeverLimitTheVaOrTheOwner() {
        MockHttpServletRequest r = req("DELETE", "/order/delete", "anna-token");
        r.setParameter("orderId", "so-1");
        assertTrue(run(r, handler(OrderController.class, "deleteOrder")));
        assertTrue(run(req("POST", "/client/create", "owner-token"), handler(ClientController.class, "createClient")));
    }
}
