package org.example.Service.auth;

import com.mongodb.client.result.UpdateResult;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.auth.TeamRoleService.AreaView;
import org.example.Service.auth.TeamRoleService.Preset;
import org.example.Service.auth.TeamRoleService.RoleInput;
import org.example.Service.auth.TeamRoleService.RoleView;
import org.example.common.BusinessException;
import org.example.config.access.Perm;
import org.example.entity.TeamRole;
import org.example.entity.Users;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TeamRoleServiceTest {

    private static final AuthUser ANNA = new AuthUser("va-anna", "Anna", "a@x", "VA", false, false);

    private MongoTemplate mongo;
    private TeamRoleService service;

    @BeforeEach
    void setUp() {
        mongo = mock(MongoTemplate.class);
        service = new TeamRoleService(mongo);
        // Anna's team already has its ready-made roles.
        when(mongo.updateFirst(any(Query.class), any(), eq(Users.class), anyString())).thenReturn(UpdateResult.acknowledged(0, 0L, null));
        when(mongo.insert(any(TeamRole.class))).thenAnswer(i -> i.getArgument(0));
    }

    private int code(Runnable r) {
        return assertThrows(BusinessException.class, r::run).getCode();
    }

    // ================================================================ permissions

    @Test
    void neededPermissionsComeAlong() {
        assertEquals(EnumSet.of(Perm.PROFIT_FORMULA, Perm.SEE_AGREEMENT, Perm.SEE_PROFIT, Perm.DROP_COSTS, Perm.STOCK_COSTS, Perm.DROP_VIEW, Perm.STOCK_VIEW),
                Perm.withNeeds(List.of(Perm.PROFIT_FORMULA)));
        assertEquals(EnumSet.of(Perm.DROP_ADD, Perm.DROP_VIEW), Perm.withNeeds(List.of(Perm.DROP_ADD)));
        assertEquals(EnumSet.of(Perm.PURCHASES, Perm.STOCK_VIEW, Perm.STOCK_COSTS), Perm.withNeeds(List.of(Perm.PURCHASES)));
        assertEquals(EnumSet.of(Perm.ITEMS, Perm.STOCK_VIEW, Perm.STOCK_COSTS), Perm.withNeeds(List.of(Perm.ITEMS)));
        assertEquals(List.of(Perm.STOCK_VIEW, Perm.STOCK_COSTS), Perm.PURCHASES.needs());
        assertEquals(EnumSet.of(Perm.DROP_COSTS, Perm.DROP_VIEW), Perm.withNeeds(List.of(Perm.DROP_COSTS)));
        assertEquals(EnumSet.noneOf(Perm.class), Perm.withNeeds(List.of(Perm.ANYONE)));
    }

    @Test
    void costsAreSplitAndOldRolesGetBoth() {
        assertFalse(Perm.choosable().contains(Perm.SEE_COSTS), "SEE_COSTS is not a choice any more");
        assertEquals(EnumSet.of(Perm.DROP_VIEW, Perm.DROP_COSTS, Perm.STOCK_COSTS), TeamRoleService.parse(List.of("DROP_VIEW", "SEE_COSTS")));
        assertEquals(EnumSet.of(Perm.DROP_COSTS, Perm.STOCK_COSTS, Perm.DROP_VIEW, Perm.STOCK_VIEW), Perm.withNeeds(List.of(Perm.SEE_COSTS)));
    }

    @Test
    void readyMadeRolesMakeSense() {
        for (Preset p : Preset.values()) {
            assertEquals(p.perms, Perm.withNeeds(p.perms), p + " lacks a permission its others need");
            assertTrue(p.perms.stream().anyMatch(Perm.PAGES::contains), p + " opens no page");
            assertFalse(p.perms.contains(Perm.ANYONE), p.name());
        }
        assertFalse(Preset.MANAGER.perms.contains(Perm.SEE_AGREEMENT));
        assertFalse(Preset.MANAGER.perms.contains(Perm.PROFIT_FORMULA));
        assertFalse(Preset.ORDER_ENTRY.perms.contains(Perm.DROP_COSTS));
        assertFalse(Preset.ORDER_ENTRY.perms.contains(Perm.STOCK_COSTS));
        assertTrue(Preset.STOCK_KEEPER.perms.contains(Perm.STOCK_COSTS));
        assertFalse(Preset.STOCK_KEEPER.perms.contains(Perm.DROP_COSTS));
        assertTrue(Preset.MANAGER.perms.containsAll(List.of(Perm.DROP_COSTS, Perm.STOCK_COSTS)));
        assertTrue(Preset.values().length > 0 && java.util.Arrays.stream(Preset.values()).noneMatch(p -> p.perms.contains(Perm.SEE_COSTS)));
        assertFalse(Preset.ORDER_ENTRY.perms.contains(Perm.DROP_DELETE));
        assertTrue(Preset.VIEWER.perms.stream().noneMatch(p -> p.name().matches(".*_(ADD|EDIT|DELETE|REFUNDS)|PURCHASES|ITEMS|REORDER")));
    }

    @Test
    void theEditorListsEveryPermissionOnce() {
        List<String> listed = new ArrayList<>();
        for (AreaView a : TeamRoleService.catalog()) {
            a.permissions().forEach(p -> listed.add(p.key()));
        }
        assertEquals(Perm.choosable().stream().map(Enum::name).toList(), listed);
    }

    // ================================================================ roles

    @Test
    void aRoleGetsWhatItsPermissionsNeed() {
        RoleView r = service.create(ANNA, new RoleInput("  Night   shift ", null, List.of("DROP_ADD")));
        assertEquals("Night shift", r.name());
        assertEquals(List.of("DROP_VIEW", "DROP_ADD"), r.permissions());
    }

    @Test
    void aRoleNeedsANameAPageAndKnownPermissions() {
        assertEquals(400, code(() -> service.create(ANNA, new RoleInput(" ", null, List.of("DROP_VIEW")))));
        assertEquals(400, code(() -> service.create(ANNA, new RoleInput("x".repeat(41), null, List.of("DROP_VIEW")))));
        assertEquals(400, code(() -> service.create(ANNA, new RoleInput("Money only", null, List.of("SEE_PROFIT")))));
        assertEquals(400, code(() -> service.create(ANNA, new RoleInput("Odd", null, List.of("DROP_VIEW", "FLY")))));
        assertEquals(400, code(() -> service.create(ANNA, new RoleInput("Odd", null, List.of("ANYONE")))));
        verify(mongo, never()).insert(any(TeamRole.class));
    }

    @Test
    void twoRolesCantShareAName() {
        when(mongo.exists(any(Query.class), eq(TeamRole.class))).thenReturn(true);
        assertEquals(409, code(() -> service.create(ANNA, new RoleInput("Order entry", null, List.of("DROP_VIEW")))));
    }

    @Test
    void aTeamHasAtMostThirtyRoles() {
        when(mongo.count(any(Query.class), eq(TeamRole.class))).thenReturn(30L);
        assertEquals(400, code(() -> service.create(ANNA, new RoleInput("One more", null, List.of("DROP_VIEW")))));
    }

    @Test
    void aRoleInUseCantBeDeleted() {
        TeamRole r = role("r1", "va-anna", "Order entry", "DROP_VIEW");
        when(mongo.findOne(any(Query.class), eq(TeamRole.class))).thenReturn(r);
        when(mongo.count(any(Query.class), eq(Users.class), anyString())).thenReturn(2L);
        BusinessException e = assertThrows(BusinessException.class, () -> service.delete(ANNA, "r1"));
        assertEquals(409, e.getCode());
        assertTrue(e.getMessage().startsWith("2 team members have the role Order entry"), e.getMessage());
    }

    @Test
    void anotherTeamsRoleIsUnknown() {
        // The query asks for Anna's team only, so Ben's role isn't found.
        when(mongo.findOne(any(Query.class), eq(TeamRole.class))).thenReturn(null);
        assertEquals(404, code(() -> service.update(ANNA, "ben-role", new RoleInput("X", null, List.of("DROP_VIEW")))));
        assertEquals(400, code(() -> service.requireForMember(ANNA, "ben-role")));
    }

    // ================================================================ a member's permissions

    @Test
    void aMemberWithoutARoleCanOnlyLook() {
        Users m = member(null);
        assertEquals(TeamRoleService.NO_ROLE, service.permsOf(m));
        Set<Perm> got = service.permsOf(member("gone"));
        assertEquals(TeamRoleService.NO_ROLE, got);
    }

    @Test
    void aMemberGetsTheirRolesPermissions() {
        when(mongo.findOne(any(Query.class), eq(TeamRole.class))).thenReturn(role("r1", "va-anna", "Packer", "STOCK_VIEW", "ITEMS", "NOT_A_PERM"));
        assertEquals(EnumSet.of(Perm.STOCK_VIEW, Perm.ITEMS), service.permsOf(member("r1")));
    }

    private static Users member(String roleId) {
        Users u = new Users();
        u.setId("m1");
        u.setRole(Users.ROLE_MEMBER);
        u.setVaId("va-anna");
        u.setTeamRoleId(roleId);
        return u;
    }

    private static TeamRole role(String id, String vaId, String name, String... perms) {
        TeamRole r = new TeamRole();
        r.setId(id);
        r.setVaId(vaId);
        r.setName(name);
        r.setPermissions(new ArrayList<>(List.of(perms)));
        return r;
    }
}
