package org.example.Service.auth;

import org.example.config.access.OrderLimits;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.BusinessException;
import org.example.config.access.Perm;
import org.example.entity.TeamRole;
import org.example.entity.Users;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The roles in a VA's team: named sets of {@link Perm permissions} (My team → Roles). Each member has one role.
 *
 * <ul>
 *   <li>A team starts with four ready-made roles (Order entry, Stock keeper, Manager, Viewer), added once the
 *       first time the VA opens their roles. The VA can change, copy and delete them like any other.</li>
 *   <li>A role in use can't be deleted: its members need another role first.</li>
 *   <li>A member's permissions are read on every call, so changing a role (or a member's role) applies at their
 *       next click, without signing in again.</li>
 *   <li>A member without a role (added before roles existed, or whose role is gone) can only look:
 *       {@link #NO_ROLE}.</li>
 * </ul>
 */
@Service
public class TeamRoleService {

    private static final Logger LOG = LoggerFactory.getLogger(TeamRoleService.class);
    static final String GONE = "This role no longer exists. Refresh the list.";
    static final int MAX_ROLES = 30;

    /** What a member without a role may do: look at orders, change nothing, see no money. */
    public static final Set<Perm> NO_ROLE = EnumSet.of(Perm.DROP_VIEW, Perm.STOCK_VIEW);

    /** The ready-made roles every team starts with. */
    public enum Preset {
        ORDER_ENTRY("Order entry", "Adds and edits dropshipping and stock orders. Sees profit, but not costs or the client agreement.",
                EnumSet.of(Perm.DROP_VIEW, Perm.DROP_ADD, Perm.DROP_EDIT, Perm.STOCK_VIEW, Perm.STOCK_ADD, Perm.STOCK_EDIT, Perm.SEE_PROFIT)),
        STOCK_KEEPER("Stock keeper", "Looks after purchases, receiving, items and stock orders. Sees costs, not profit or the client agreement.",
                EnumSet.of(Perm.STOCK_VIEW, Perm.STOCK_ADD, Perm.STOCK_EDIT, Perm.STOCK_REFUNDS, Perm.PURCHASES, Perm.ITEMS,
                        Perm.REORDER, Perm.STOCK_COSTS)),
        MANAGER("Manager", "Runs the day-to-day work: everything except the client agreement, the profit formula and the team.",
                managerPerms()),
        VIEWER("Viewer", "Read-only, e.g. an accountant: dashboards, reports and Excel export. Changes nothing.",
                EnumSet.of(Perm.DROP_VIEW, Perm.STOCK_VIEW, Perm.SEE_PROFIT, Perm.DROP_COSTS, Perm.STOCK_COSTS, Perm.EXPORT, Perm.REPORTS));

        public final String label;
        public final String description;
        public final Set<Perm> perms;

        Preset(String label, String description, Set<Perm> perms) {
            this.label = label;
            this.description = description;
            this.perms = perms;
        }

        private static Set<Perm> managerPerms() {
            Set<Perm> s = EnumSet.copyOf(Perm.choosable());
            s.remove(Perm.SEE_AGREEMENT);
            s.remove(Perm.PROFIT_FORMULA);
            return s;
        }
    }

    /** What the VA types in. */
    public record RoleInput(String name, String description, List<String> permissions, Integer lockAfterDays, Boolean ownOrdersOnly) {
        public RoleInput(String name, String description, List<String> permissions) {
            this(name, description, permissions, null, null);
        }
    }

    /** A role as the My team page shows it. */
    public record RoleView(String id, String name, String description, List<String> permissions, String preset, int memberCount,
                           Instant updatedAt, Integer lockAfterDays, boolean ownOrdersOnly) {
    }

    /** One permission, for the role editor. */
    public record PermView(String key, String label, String hint, List<String> needs) {
    }

    public record AreaView(String key, String label, List<PermView> permissions) {
    }

    /** The roles of a team, plus every permission (grouped) for the editor. */
    public record RolesView(List<RoleView> roles, List<AreaView> catalog) {
    }

    private final MongoTemplate mongo;

    private org.example.Service.team.ActivityService activity;

    public TeamRoleService(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /** Set by Spring; absent in plain unit tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setActivity(org.example.Service.team.ActivityService activity) {
        this.activity = activity;
    }

    private void log(String action, String summary, java.util.List<org.example.entity.ActivityEntry.Change> changes, String ref) {
        if (activity != null) {
            activity.record(null, org.example.Service.team.ActivityService.TEAM, action, summary, changes, ref);
        }
    }

    /** A role's settings as the activity log shows them. */
    private static Map<String, String> roleFields(TeamRole r) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("Name", r.getName());
        m.put("Description", r.getDescription());
        List<String> labels = new java.util.ArrayList<>();
        for (AreaView a : catalog()) {
            for (PermView p : a.permissions()) {
                if (r.getPermissions() != null && r.getPermissions().contains(p.key())) {
                    labels.add(p.label());
                }
            }
        }
        m.put("Permissions", labels.isEmpty() ? "Look only" : String.join(", ", labels));
        m.put("Locked after", r.getLockAfterDays() == null ? "Off" : r.getLockAfterDays() + " day(s)");
        m.put("Only their own orders", Boolean.TRUE.equals(r.getOwnOrdersOnly()) ? "Yes" : "No");
        return m;
    }

    // ================================================================ for the VA

    public RolesView list(AuthUser va) {
        seedOnce(va.vaId(), va.id());
        List<TeamRole> roles = mongo.find(new Query(Criteria.where("vaId").is(va.vaId())).with(Sort.by("createdAt", "name")), TeamRole.class);
        Map<String, Integer> counts = memberCounts(va.vaId());
        return new RolesView(roles.stream().map(r -> view(r, counts.getOrDefault(r.getId(), 0))).toList(), catalog());
    }

    public RoleView create(AuthUser va, RoleInput in) {
        seedOnce(va.vaId(), va.id());
        if (mongo.count(new Query(Criteria.where("vaId").is(va.vaId())), TeamRole.class) >= MAX_ROLES) {
            throw BusinessException.badRequest("A team can have up to " + MAX_ROLES + " roles. Delete one you don't use first.");
        }
        TeamRole r = new TeamRole();
        r.setVaId(va.vaId());
        apply(r, va, in, null);
        r.setCreatedAt(r.getUpdatedAt());
        r.setCreatedBy(va.id());
        TeamRole saved = mongo.insert(r);
        LOG.info("{} added team role {}", va.email(), saved.getName());
        log("ADDED", "Added the role " + saved.getName(), List.of(), saved.getId());
        return view(saved, 0);
    }

    public RoleView update(AuthUser va, String id, RoleInput in) {
        TeamRole r = require(va, id);
        Map<String, String> before = roleFields(r);
        apply(r, va, in, r.getId());
        mongo.save(r);
        var changes = org.example.Service.team.ActivityService.diff(before, roleFields(r));
        if (!changes.isEmpty()) {
            log("CHANGED", "Changed the role " + r.getName(), changes, r.getId());
        }
        return view(r, memberCounts(va.vaId()).getOrDefault(r.getId(), 0));
    }

    public void delete(AuthUser va, String id) {
        TeamRole r = require(va, id);
        long using = mongo.count(membersOf(va.vaId()).addCriteria(Criteria.where("teamRoleId").is(r.getId())), Users.class, AuthService.USERS);
        if (using > 0) {
            throw BusinessException.conflict(using + (using == 1 ? " team member has" : " team members have")
                    + " the role " + r.getName() + ". Give them another role first.");
        }
        mongo.remove(new Query(Criteria.where("_id").is(r.getId())), TeamRole.class);
        LOG.info("{} deleted team role {}", va.email(), r.getName());
        log("DELETED", "Deleted the role " + r.getName(), List.of(), r.getId());
    }

    /** A role of this team (for giving it to a member); 400 when it isn't one. */
    public TeamRole requireForMember(AuthUser va, String id) {
        TeamRole r = find(va.vaId(), id);
        if (r == null) {
            throw BusinessException.badRequest("Pick a role from the list (that one no longer exists).");
        }
        return r;
    }

    // ================================================================ for sign-in

    /** What this team member may do now: their role's permissions, or {@link #NO_ROLE}. */
    public Set<Perm> permsOf(Users member) {
        return permsOf(roleOf(member));
    }

    /** A role's permissions ({@link #NO_ROLE} for none). */
    public static Set<Perm> permsOf(TeamRole r) {
        return r == null ? EnumSet.copyOf(NO_ROLE) : parse(r.getPermissions());
    }

    /** A role's order limits (none for no role). */
    public static OrderLimits limitsOf(TeamRole r) {
        if (r == null) {
            return OrderLimits.NONE;
        }
        Integer days = r.getLockAfterDays() != null && r.getLockAfterDays() > 0 ? r.getLockAfterDays() : null;
        return new OrderLimits(days, Boolean.TRUE.equals(r.getOwnOrdersOnly()));
    }

    /** The member's role (only one of their own VA's roles counts), or null. */
    public TeamRole roleOf(Users member) {
        return member == null ? null : find(member.getVaId(), member.getTeamRoleId());
    }

    // ================================================================ helpers

    /** The ready-made roles, the first time a team's roles are needed. Never again (deleted ones stay deleted). */
    void seedOnce(String vaId, String by) {
        if (vaId == null) {
            return;
        }
        // Claim the seeding first, so two calls at the same moment don't both add the roles.
        var claimed = mongo.updateFirst(new Query(Criteria.where("_id").is(vaId).and("rolesSeededAt").is(null)),
                new Update().set("rolesSeededAt", Instant.now()), Users.class, AuthService.USERS);
        if (claimed.getModifiedCount() == 0) {
            return;
        }
        Instant now = Instant.now();
        int i = 0;
        for (Preset p : Preset.values()) {
            TeamRole r = new TeamRole();
            r.setVaId(vaId);
            r.setName(p.label);
            r.setDescription(p.description);
            r.setPermissions(keys(p.perms));
            r.setPreset(p.name());
            r.setCreatedAt(now.plusMillis(i++)); // keeps the ready-made order in the list
            r.setUpdatedAt(r.getCreatedAt());
            r.setCreatedBy(by);
            mongo.insert(r);
        }
    }

    private void apply(TeamRole r, AuthUser va, RoleInput in, String selfId) {
        if (in == null) {
            throw BusinessException.badRequest("Send the role's name and permissions.");
        }
        String name = in.name() == null ? "" : in.name().trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw BusinessException.badRequest("Give the role a name, e.g. Order entry.");
        }
        if (name.length() > 40) {
            throw BusinessException.badRequest("Use at most 40 characters for the role name.");
        }
        String description = in.description() == null ? "" : in.description().trim().replaceAll("\\s+", " ");
        if (description.length() > 160) {
            throw BusinessException.badRequest("Use at most 160 characters for the description.");
        }
        List<Perm> chosen = new ArrayList<>();
        for (String k : in.permissions() == null ? List.<String>of() : in.permissions()) {
            Perm p = Perm.parse(k);
            if (p == null) {
                throw BusinessException.badRequest("Unknown permission: " + k + ". Refresh the page and try again.");
            }
            chosen.add(p);
        }
        Set<Perm> perms = Perm.withNeeds(chosen);
        if (perms.stream().noneMatch(Perm.PAGES::contains)) {
            throw BusinessException.badRequest("Let this role see dropshipping, stock or the price tracker, "
                    + "otherwise there is nothing for its members to open.");
        }
        Query same = new Query(Criteria.where("vaId").is(va.vaId())
                .and("name").regex("^" + java.util.regex.Pattern.quote(name) + "$", "i"));
        if (selfId != null) {
            same.addCriteria(Criteria.where("_id").ne(selfId));
        }
        if (mongo.exists(same, TeamRole.class)) {
            throw BusinessException.conflict("There is already a role called " + name + ". Pick another name.");
        }
        Integer lock = in.lockAfterDays() == null || in.lockAfterDays() == 0 ? null : in.lockAfterDays();
        if (lock != null && (lock < 1 || lock > OrderLimits.MAX_LOCK_DAYS)) {
            throw BusinessException.badRequest("Lock orders after 1 to " + OrderLimits.MAX_LOCK_DAYS + " days, or switch the lock off.");
        }
        r.setLockAfterDays(lock);
        r.setOwnOrdersOnly(Boolean.TRUE.equals(in.ownOrdersOnly()) ? true : null);
        r.setName(name);
        r.setDescription(description.isEmpty() ? null : description);
        r.setPermissions(keys(perms));
        r.setUpdatedAt(Instant.now());
        r.setUpdatedBy(va.id());
    }

    private TeamRole require(AuthUser va, String id) {
        TeamRole r = find(va.vaId(), id);
        if (r == null) {
            throw BusinessException.notFound(GONE);
        }
        return r;
    }

    private TeamRole find(String vaId, String id) {
        if (vaId == null || id == null || id.isBlank()) {
            return null;
        }
        return mongo.findOne(new Query(Criteria.where("_id").is(id.trim()).and("vaId").is(vaId)), TeamRole.class);
    }

    private static Query membersOf(String vaId) {
        return new Query(Criteria.where("vaId").is(vaId).and("role").is(Users.ROLE_MEMBER).and("removedAt").is(null));
    }

    private Map<String, Integer> memberCounts(String vaId) {
        Query q = membersOf(vaId);
        q.fields().include("teamRoleId");
        Map<String, Integer> out = new HashMap<>();
        for (Users u : mongo.find(q, Users.class, AuthService.USERS)) {
            if (u.getTeamRoleId() != null) {
                out.merge(u.getTeamRoleId(), 1, Integer::sum);
            }
        }
        return out;
    }

    private static RoleView view(TeamRole r, int members) {
        OrderLimits l = limitsOf(r);
        return new RoleView(r.getId(), r.getName(), r.getDescription(), keys(parse(r.getPermissions())), r.getPreset(), members, r.getUpdatedAt(),
                l.lockAfterDays(), l.ownOrdersOnly());
    }

    /** Every permission a VA can give, grouped as the editor shows them. */
    public static List<AreaView> catalog() {
        List<AreaView> out = new ArrayList<>();
        for (Perm.Area a : Perm.Area.values()) {
            List<PermView> perms = Perm.choosable().stream().filter(p -> p.area == a)
                    .map(p -> new PermView(p.name(), p.label, p.hint, p.needs().stream().map(Enum::name).toList())).toList();
            out.add(new AreaView(a.name(), a.label, perms));
        }
        return out;
    }

    static Set<Perm> parse(Collection<String> keys) {
        Set<Perm> out = EnumSet.noneOf(Perm.class);
        if (keys != null) {
            for (String k : keys) {
                Perm p = Perm.parse(k);
                if (p != null) {
                    out.add(p);
                }
            }
        }
        return Perm.expand(out);
    }

    /**
     * Costs used to be one permission (SEE_COSTS); now dropshipping and stock costs are separate. Roles saved before
     * get both, so nobody loses what they could see.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void splitCosts() {
        try {
            for (TeamRole r : mongo.find(new Query(Criteria.where("permissions").is(Perm.SEE_COSTS.name())), TeamRole.class)) {
                r.setPermissions(new ArrayList<>(keys(parse(r.getPermissions()))));
                mongo.save(r);
            }
        } catch (RuntimeException e) {
            LOG.warn("Could not split the cost permission of saved roles: {}", e.getMessage());
        }
    }

    /** Permission names in the catalog order. */
    static List<String> keys(Collection<Perm> perms) {
        return Perm.choosable().stream().filter(perms::contains).map(Enum::name).toList();
    }
}
