package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.AuthException;
import org.example.config.access.Access.Kind;
import org.example.entity.Client;
import org.example.entity.PurchaseOrder;
import org.example.entity.SalesOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AccessServiceTest {

    private static final AuthUser OWNER = new AuthUser("o1", "Owner", "o@x", "OWNER", true, false);
    private static final AuthUser ANNA = new AuthUser("va-anna", "Anna", "a@x", "VA", false, false);
    private static final AuthUser SARA = new AuthUser("m-sara", "Sara", "s@x", "MEMBER", false, false, "va-anna");

    private MongoTemplate mongo;
    private AccessService access;
    private final Map<String, Client> clients = new HashMap<>();
    private final Map<String, SalesOrder> orders = new HashMap<>();
    private final Map<String, PurchaseOrder> purchases = new HashMap<>();

    private static String idOf(Query q) {
        return String.valueOf(q.getQueryObject().get("_id"));
    }

    @BeforeEach
    void setUp() {
        mongo = mock(MongoTemplate.class);
        access = new AccessService(mongo);
        when(mongo.findOne(any(Query.class), eq(Client.class))).thenAnswer(i -> clients.get(idOf(i.getArgument(0))));
        when(mongo.findOne(any(Query.class), eq(SalesOrder.class))).thenAnswer(i -> orders.get(idOf(i.getArgument(0))));
        when(mongo.findOne(any(Query.class), eq(PurchaseOrder.class))).thenAnswer(i -> purchases.get(idOf(i.getArgument(0))));
        client("c-anna", "va-anna");
        client("c-ben", "va-ben");
        client("c-legacy", null);
        order("so-anna", "c-anna");
        order("so-ben", "c-ben");
        order("so-orphan", "c-deleted");
        order("so-noclient", null);
        PurchaseOrder po = new PurchaseOrder();
        po.setClientId("c-ben");
        purchases.put("po-ben", po);
    }

    private void client(String id, String userId) {
        Client c = new Client();
        c.setId(id);
        c.setUserId(userId);
        clients.put(id, c);
    }

    private void order(String id, String clientId) {
        SalesOrder o = new SalesOrder();
        o.setClientId(clientId);
        orders.put(id, o);
    }

    private int refused(AuthUser u, Kind k, String id) {
        return assertThrows(AuthException.class, () -> access.check(u, k, id)).getStatus();
    }

    @Test
    void theOwnerReachesEverythingWithoutALookup() {
        assertDoesNotThrow(() -> access.check(OWNER, Kind.CLIENT, "c-ben"));
        assertDoesNotThrow(() -> access.check(OWNER, Kind.SALES_ORDER, "so-ben"));
        verifyNoInteractions(mongo);
    }

    @Test
    void aVaReachesOnlyTheirOwnClients() {
        assertDoesNotThrow(() -> access.check(ANNA, Kind.CLIENT, "c-anna"));
        assertDoesNotThrow(() -> access.check(ANNA, Kind.CLIENT, " c-anna "));
        assertEquals(403, refused(ANNA, Kind.CLIENT, "c-ben"));
        // A client nobody owns (old data) is the owner's business only.
        assertEquals(403, refused(ANNA, Kind.CLIENT, "c-legacy"));
    }

    @Test
    void recordsAreTracedToTheirClient() {
        assertDoesNotThrow(() -> access.check(ANNA, Kind.SALES_ORDER, "so-anna"));
        AuthException e = assertThrows(AuthException.class, () -> access.check(ANNA, Kind.SALES_ORDER, "so-ben"));
        assertEquals(403, e.getStatus());
        assertEquals(AccessService.NOT_YOURS_RECORD, e.getMessage());
        assertEquals(403, refused(ANNA, Kind.PURCHASE_ORDER, "po-ben"));
    }

    @Test
    void recordsOfAGoneClientOrNoClientAreRefused() {
        assertEquals(403, refused(ANNA, Kind.SALES_ORDER, "so-orphan"));
        assertEquals(403, refused(ANNA, Kind.SALES_ORDER, "so-noclient"));
    }

    @Test
    void blankOrUnknownIdsAreLeftToTheEndpoint() {
        assertDoesNotThrow(() -> access.check(ANNA, Kind.CLIENT, null));
        assertDoesNotThrow(() -> access.check(ANNA, Kind.CLIENT, "  "));
        assertDoesNotThrow(() -> access.check(ANNA, Kind.CLIENT, "c-missing"));
        assertDoesNotThrow(() -> access.check(ANNA, Kind.SALES_ORDER, "so-missing"));
        assertDoesNotThrow(() -> access.check(ANNA, Kind.NONE, "anything"));
    }

    @Test
    void aTeamMemberHasNoClientsUntilGivenSome() {
        // Step 1: members exist but no client is assigned yet, not even their own VA's.
        AuthException e = assertThrows(AuthException.class, () -> access.check(SARA, Kind.CLIENT, "c-anna"));
        assertEquals(403, e.getStatus());
        assertEquals(AccessService.NOT_GIVEN, e.getMessage());
        assertEquals(403, refused(SARA, Kind.SALES_ORDER, "so-anna"));
    }

    private static AuthUser member(String id, String vaId, java.util.Set<String> clientIds) {
        return new AuthUser(id, id, id + "@x", "MEMBER", false, false, vaId, java.util.EnumSet.allOf(Perm.class), clientIds);
    }

    @Test
    void aTeamMemberReachesTheClientsTheyWereGiven() {
        client("c-anna2", "va-anna");
        order("so-anna2", "c-anna2");
        AuthUser lina = member("m-lina", "va-anna", java.util.Set.of("c-anna"));
        assertDoesNotThrow(() -> access.check(lina, Kind.CLIENT, "c-anna"));
        assertDoesNotThrow(() -> access.check(lina, Kind.SALES_ORDER, "so-anna"));
        // Another client of the same VA they weren't given: refused, with the "ask your VA" message.
        AuthException e = assertThrows(AuthException.class, () -> access.check(lina, Kind.CLIENT, "c-anna2"));
        assertEquals(AccessService.NOT_GIVEN, e.getMessage());
        assertEquals(403, refused(lina, Kind.SALES_ORDER, "so-anna2"));
    }

    @Test
    void everyClientMeansEveryClientOfTheirOwnVa() {
        AuthUser all = member("m-all", "va-anna", null);
        assertDoesNotThrow(() -> access.check(all, Kind.CLIENT, "c-anna"));
        assertDoesNotThrow(() -> access.check(all, Kind.SALES_ORDER, "so-anna"));
        assertEquals(403, refused(all, Kind.CLIENT, "c-ben"));
        assertEquals(403, refused(all, Kind.PURCHASE_ORDER, "po-ben"));
        assertEquals(403, refused(all, Kind.CLIENT, "c-legacy"));
    }

    @Test
    void anotherVasClientIdInTheListDoesNothing() {
        // Even if a stray id got into the list, the client must belong to the member's own VA.
        AuthUser odd = member("m-odd", "va-anna", java.util.Set.of("c-anna", "c-ben"));
        assertEquals(403, refused(odd, Kind.CLIENT, "c-ben"));
        AuthUser noVa = member("m-nova", null, null);
        assertEquals(403, refused(noVa, Kind.CLIENT, "c-anna"));
    }

    @Test
    void noUserIsUnauthorized() {
        assertEquals(401, refused(null, Kind.CLIENT, "c-anna"));
    }
}
