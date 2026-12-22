package org.example.Service.auth;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.auth.AuthService.CredentialResult;
import org.example.Service.auth.AuthService.UserView;
import org.example.Service.team.ActivityService;
import org.example.common.BusinessException;
import org.example.entity.ActivityEntry.Change;
import org.example.entity.AddOrderDraft;
import org.example.entity.Client;
import org.example.entity.UserPreferences;
import org.example.entity.Users;
import org.example.repository.ClientRepository;
import org.example.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A VA's team: the people who help them run their clients' eBay accounts. The VA adds, edits, switches off and
 * removes members; each member signs in with their own email and password. One email is one account, so a person
 * can be in one team only (and can't also be a VA or the owner).
 *
 * <p>Removing a member keeps their record (marked removed) so orders they added still show who added them; they
 * can't sign in, aren't listed, and their email can be used again.
 */
@Service
public class TeamService {

    private static final Logger LOG = LoggerFactory.getLogger(TeamService.class);
    static final String GONE = "This team member no longer exists. Refresh the list.";

    private final MongoTemplate mongo;
    private final UserRepository users;
    private final AuthService auth;
    private final TeamRoleService roles;
    private final ClientRepository clients;
    private final ActivityService activity;

    public TeamService(MongoTemplate mongo, UserRepository users, AuthService auth, TeamRoleService roles, ClientRepository clients,
                       ActivityService activity) {
        this.mongo = mongo;
        this.users = users;
        this.auth = auth;
        this.roles = roles;
        this.clients = clients;
        this.activity = activity;
    }

    /**
     * What the VA types in. Blank password = a temporary one is made. {@code active} only on edit. {@code roleId}: one
     * of the team's roles; on edit null keeps the current one; a member without a role can only look.
     * {@code allClients} / {@code clientIds}: which of the VA's clients they work on; on edit both null keep them.
     */
    public record MemberInput(String name, String email, String title, String contactNumber, String password, Boolean active,
                              String roleId, Boolean allClients, List<String> clientIds) {
        public MemberInput(String name, String email, String title, String contactNumber, String password, Boolean active) {
            this(name, email, title, contactNumber, password, active, null, null, null);
        }

        public MemberInput(String name, String email, String title, String contactNumber, String password, Boolean active,
                           String roleId) {
            this(name, email, title, contactNumber, password, active, roleId, null, null);
        }
    }

    /** Who works on one client: the team members given it (members with every client always do). */
    public record ClientTeamInput(List<String> memberIds) {
    }

    public List<UserView> list(AuthUser va) {
        Query q = new Query(Criteria.where("vaId").is(va.vaId()).and("role").is(Users.ROLE_MEMBER).and("removedAt").is(null))
                .with(Sort.by(Sort.Direction.ASC, "name"));
        return mongo.find(q, Users.class, AuthService.USERS).stream().map(auth::view).toList();
    }

    public CredentialResult add(AuthUser va, MemberInput in) {
        if (in == null) {
            throw BusinessException.badRequest("Send the new member's details.");
        }
        String email = AuthService.cleanEmail(in.email());
        String name = AuthService.cleanName(in.name());
        if (auth.findByEmail(email) != null) {
            throw BusinessException.conflict(email + " already has an account. Each person can be in one team only; use another email.");
        }
        boolean generated = in.password() == null || in.password().isBlank();
        String pwd = generated ? PasswordHasher.temporaryPassword() : in.password();
        if (!generated) {
            String weak = PasswordHasher.weakness(pwd, email, name);
            if (weak != null) {
                throw BusinessException.badRequest(weak);
            }
        }
        Users u = new Users();
        u.setName(name);
        u.setEmail(email);
        u.setRole(Users.ROLE_MEMBER);
        u.setVaId(va.vaId());
        u.setTitle(cleanTitle(in.title()));
        u.setContactNumber(cleanPhone(in.contactNumber()));
        if (in.roleId() != null && !in.roleId().isBlank()) {
            u.setTeamRoleId(roles.requireForMember(va, in.roleId()).getId());
        }
        // No clients picked = signs in but sees no client until the VA gives them one.
        u.setAllClients(Boolean.TRUE.equals(in.allClients()));
        u.setClientIds(Boolean.TRUE.equals(in.allClients()) ? List.of() : cleanClientIds(va, in.clientIds()));
        u.setDateTime(LocalDateTime.now());
        u.setActive(true);
        u.setMustChangePassword(true);
        u.setPasswordHash(PasswordHasher.hash(pwd));
        u.setPasswordChangedAt(Instant.now());
        u.setCreatedBy(va.id());
        Users saved = users.save(u);
        LOG.info("{} added team member {}", va.email(), email);
        activity.record(null, ActivityService.TEAM, "ADDED", "Added " + name + " to the team" + (roleName(saved.getTeamRoleId()) == null ? "" : " as " + roleName(saved.getTeamRoleId())), saved.getId());
        return new CredentialResult(auth.view(saved), pwd);
    }

    public UserView update(AuthUser va, String id, MemberInput in) {
        if (in == null) {
            throw BusinessException.badRequest("Send the member's details.");
        }
        Users u = requireMember(va, id);
        String email = AuthService.cleanEmail(in.email());
        Users clash = auth.findByEmail(email);
        if (clash != null && !clash.getId().equals(u.getId())) {
            throw BusinessException.conflict(email + " already has an account. Use another email.");
        }
        Update up = new Update().set("name", AuthService.cleanName(in.name())).set("email", email)
                .set("title", cleanTitle(in.title())).set("contactNumber", cleanPhone(in.contactNumber()));
        if (in.active() != null) {
            up.set("active", in.active());
        }
        if (in.roleId() != null && !in.roleId().isBlank()) {
            // Applies at the member's next click: permissions are read on every call.
            up.set("teamRoleId", roles.requireForMember(va, in.roleId()).getId());
        }
        if (in.allClients() != null || in.clientIds() != null) {
            // Also at their next click: the clients a member works on are read on every call.
            boolean all = Boolean.TRUE.equals(in.allClients());
            up.set("allClients", all).set("clientIds", all ? List.of() : cleanClientIds(va, in.clientIds()));
        }
        mongo.updateFirst(idQuery(u.getId()), up, Users.class, AuthService.USERS);
        Users after = auth.requireUser(u.getId());
        List<Change> changes = new java.util.ArrayList<>(ActivityService.diff(memberFields(u), memberFields(after)));
        if (!changes.isEmpty()) {
            activity.record(null, ActivityService.TEAM, "CHANGED", "Changed " + after.getName(), changes, after.getId());
        }
        // Switched off: no session clean-up here. authenticate() checks it on every call, so the very next one is
        // refused with a clear "switched off" (not a vague "session ended"), and the session goes then.
        return auth.view(auth.requireUser(u.getId()));
    }

    /** New temporary password, shown once to the VA; the member is signed out and picks their own at next sign-in. */
    public CredentialResult resetPassword(AuthUser va, String id) {
        Users u = requireMember(va, id);
        String pwd = PasswordHasher.temporaryPassword();
        mongo.updateFirst(idQuery(u.getId()), new Update().set("passwordHash", PasswordHasher.hash(pwd))
                .set("passwordChangedAt", Instant.now()).set("mustChangePassword", true), Users.class, AuthService.USERS);
        auth.signOutEverywhere(u.getId());
        LOG.info("{} reset the password of team member {}", va.email(), u.getEmail());
        activity.record(null, ActivityService.TEAM, "PASSWORD", "Made a new temporary password for " + u.getName(), u.getId());
        return new CredentialResult(auth.view(auth.requireUser(u.getId())), pwd);
    }

    public void signOut(AuthUser va, String id) {
        auth.signOutEverywhere(requireMember(va, id).getId());
    }

    /**
     * Takes the member off the team: signed out at once, can't sign in, not listed, email free again. Their own
     * leftovers (order drafts, screen settings) go; the work they did stays, under their name.
     */
    public void remove(AuthUser va, String id) {
        Users u = requireMember(va, id);
        mongo.updateFirst(idQuery(u.getId()), new Update().set("removedAt", Instant.now()).set("active", false),
                Users.class, AuthService.USERS);
        // Sessions stay until their next call, which answers "no longer exists" and ends them (see authenticate()).
        mongo.remove(new Query(Criteria.where("userId").is(u.getId())), AddOrderDraft.class);
        mongo.remove(idQuery(u.getId()), UserPreferences.class);
        LOG.info("{} removed team member {}", va.email(), u.getEmail());
        activity.record(null, ActivityService.TEAM, "DELETED", "Removed " + u.getName() + " from the team", u.getId());
    }

    /** What the VA asks for when a member leaves or goes on holiday: their clients move to another member. */
    public record HandoverInput(String toId, Boolean switchOff) {
    }

    /**
     * Moves every client of member {@code fromId} to member {@code toId} in one go (the receiver keeps their own
     * clients too). {@code switchOff}: the first member is also switched off and signed out.
     */
    public List<UserView> handover(AuthUser va, String fromId, HandoverInput in) {
        Users from = requireMember(va, fromId);
        if (in == null || in.toId() == null || in.toId().isBlank()) {
            throw BusinessException.badRequest("Pick who takes over " + from.getName() + "'s clients.");
        }
        Users to = requireMember(va, in.toId());
        if (to.getId().equals(from.getId())) {
            throw BusinessException.badRequest("Pick another member: " + from.getName() + " can't take over from themselves.");
        }
        boolean fromAll = Boolean.TRUE.equals(from.getAllClients());
        List<String> moving = fromAll ? clients.findByUserId(va.vaId()).stream().map(Client::getId).toList()
                : from.getClientIds() == null ? List.of() : from.getClientIds();
        if (moving.isEmpty() && !Boolean.TRUE.equals(in.switchOff())) {
            throw BusinessException.badRequest(from.getName() + " has no clients to hand over.");
        }
        int gained = 0;
        if (!moving.isEmpty() && !Boolean.TRUE.equals(to.getAllClients())) {
            if (fromAll) {
                mongo.updateFirst(idQuery(to.getId()), new Update().set("allClients", true).set("clientIds", List.of()), Users.class, AuthService.USERS);
                gained = moving.size() - (to.getClientIds() == null ? 0 : to.getClientIds().size());
            } else {
                LinkedHashSet<String> merged = new LinkedHashSet<>(to.getClientIds() == null ? List.of() : to.getClientIds());
                int had = merged.size();
                merged.addAll(moving);
                gained = merged.size() - had;
                mongo.updateFirst(idQuery(to.getId()), new Update().set("clientIds", List.copyOf(merged)), Users.class, AuthService.USERS);
            }
        }
        Update off = new Update().set("allClients", false).set("clientIds", List.of());
        if (Boolean.TRUE.equals(in.switchOff())) {
            off.set("active", false);
        }
        mongo.updateFirst(idQuery(from.getId()), off, Users.class, AuthService.USERS);
        if (Boolean.TRUE.equals(in.switchOff())) {
            auth.signOutEverywhere(from.getId());
        }
        LOG.info("{} handed {} client(s) from {} to {}", va.email(), moving.size(), from.getEmail(), to.getEmail());
        activity.record(null, ActivityService.TEAM, "HANDOVER", "Handed " + from.getName() + "'s " + moving.size() + " client"
                + (moving.size() == 1 ? "" : "s") + " to " + to.getName() + (Boolean.TRUE.equals(in.switchOff()) ? " and switched " + from.getName() + " off" : ""),
                from.getId());
        return list(va);
    }

    /** A member's settings as the activity log shows them. */
    private Map<String, String> memberFields(Users u) {
        String clientsText;
        if (Boolean.TRUE.equals(u.getAllClients())) {
            clientsText = "All clients";
        } else {
            List<String> ids = u.getClientIds() == null ? List.of() : u.getClientIds();
            clientsText = ids.isEmpty() ? "None" : clients.findAllById(ids).stream().map(Client::getClientName).sorted().collect(Collectors.joining(", "));
        }
        Map<String, String> m = new LinkedHashMap<>();
        m.put("Name", u.getName());
        m.put("Email", u.getEmail());
        m.put("Job title", u.getTitle());
        m.put("Phone", u.getContactNumber());
        m.put("Role", roleName(u.getTeamRoleId()));
        m.put("Clients", clientsText);
        m.put("Switched on", Boolean.FALSE.equals(u.getActive()) ? "No" : "Yes");
        return m;
    }

    private String roleName(String roleId) {
        if (roleId == null) {
            return null;
        }
        org.example.entity.TeamRole r = mongo.findById(roleId, org.example.entity.TeamRole.class);
        return r == null ? null : r.getName();
    }

    // ================================================================ overview

    /** One row of the team overview. */
    public record MemberStats(String id, String name, String title, String roleName, boolean active, Instant lastActiveAt,
                              int clientCount, long ordersToday, long ordersWeek) {
    }

    public record Overview(List<MemberStats> members, long ordersToday, long ordersWeek, int activeToday, LocalDate weekStart) {
    }

    /**
     * Orders each member added today and this week (Monday on, in the VA's zone), when they last did something and
     * how many clients they work on. The VA's own row comes first.
     */
    public Overview overview(AuthUser va, String zone) {
        ZoneId z = zoneOf(zone);
        LocalDate today = LocalDate.now(z);
        LocalDate monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        Instant dayStart = today.atStartOfDay(z).toInstant();
        Instant weekStart = monday.atStartOfDay(z).toInstant();
        int vaClients = clients.findByUserId(va.vaId()).size();

        List<Users> people = new java.util.ArrayList<>();
        Users me = users.findById(va.vaId()).orElse(null);
        if (me != null) {
            people.add(me);
        }
        people.addAll(mongo.find(new Query(Criteria.where("vaId").is(va.vaId()).and("role").is(Users.ROLE_MEMBER).and("removedAt").is(null))
                .with(Sort.by(Sort.Direction.ASC, "name")), Users.class, AuthService.USERS));
        List<MemberStats> rows = new java.util.ArrayList<>();
        long totalToday = 0;
        long totalWeek = 0;
        int activeToday = 0;
        for (Users u : people) {
            long today1 = addedSince(u.getId(), dayStart);
            long week = addedSince(u.getId(), weekStart);
            totalToday += today1;
            totalWeek += week;
            Instant last = u.getLastActiveAt() != null ? u.getLastActiveAt() : u.getLastLoginAt();
            if (last != null && !last.isBefore(dayStart)) {
                activeToday++;
            }
            boolean member = u.memberRole();
            int count = !member || Boolean.TRUE.equals(u.getAllClients()) ? vaClients : (u.getClientIds() == null ? 0 : u.getClientIds().size());
            rows.add(new MemberStats(u.getId(), u.getName(), member ? u.getTitle() : "You", member ? roleName(u.getTeamRoleId()) : "VA",
                    !Boolean.FALSE.equals(u.getActive()), last, count, today1, week));
        }
        return new Overview(rows, totalToday, totalWeek, activeToday, monday);
    }

    /** Dropshipping and stock orders this person added since {@code from}. */
    private long addedSince(String userId, Instant from) {
        long drop = mongo.count(new Query(Criteria.where("createdBy").is(userId).and("createdAt").gte(from)),
                org.example.Service.dropship.DropshipDataService.ORDERS);
        long stock = mongo.count(new Query(Criteria.where("createdBy").is(userId)
                        .and("createdDate").gte(LocalDateTime.ofInstant(from, ZoneId.systemDefault()))),
                org.example.entity.SalesOrder.class);
        return drop + stock;
    }

    private static ZoneId zoneOf(String zone) {
        try {
            return zone == null || zone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(zone.trim());
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    /**
     * Sets who works on one client (the interceptor already checked the client is the VA's). Members not in the
     * list lose it; a member who had every client keeps all the others.
     */
    public List<UserView> setClientTeam(AuthUser va, String clientId, ClientTeamInput in) {
        String cid = clientId == null ? "" : clientId.trim();
        List<String> vaClients = clients.findByUserId(va.vaId()).stream().map(Client::getId).toList();
        if (!vaClients.contains(cid)) {
            throw BusinessException.notFound("This client no longer exists. Refresh the page.");
        }
        Set<String> wanted = new HashSet<>(in == null || in.memberIds() == null ? List.of() : in.memberIds());
        List<Users> team = mongo.find(new Query(Criteria.where("vaId").is(va.vaId()).and("role").is(Users.ROLE_MEMBER)
                .and("removedAt").is(null)), Users.class, AuthService.USERS);
        Set<String> known = new HashSet<>();
        team.forEach(m -> known.add(m.getId()));
        if (!known.containsAll(wanted)) {
            throw BusinessException.badRequest("One of these people is no longer on your team. Refresh the page.");
        }
        for (Users m : team) {
            boolean all = Boolean.TRUE.equals(m.getAllClients());
            boolean has = all || (m.getClientIds() != null && m.getClientIds().contains(cid));
            boolean want = wanted.contains(m.getId());
            if (has == want) {
                continue;
            }
            Update up;
            if (want) {
                up = new Update().addToSet("clientIds", cid);
            } else if (all) {
                up = new Update().set("allClients", false).set("clientIds", vaClients.stream().filter(x -> !x.equals(cid)).toList());
            } else {
                up = new Update().pull("clientIds", cid);
            }
            mongo.updateFirst(idQuery(m.getId()), up, Users.class, AuthService.USERS);
        }
        LOG.info("{} changed who works on client {}", va.email(), cid);
        activity.record(cid, ActivityService.TEAM, "CHANGED", "Changed who works on this client", cid);
        return list(va);
    }

    /** The VA's own clients only, each once, in the order picked. */
    private List<String> cleanClientIds(AuthUser va, List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<String> theirs = new HashSet<>();
        clients.findByUserId(va.vaId()).forEach(c -> theirs.add(c.getId()));
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String id : ids) {
            String t = id == null ? "" : id.trim();
            if (t.isEmpty()) {
                continue;
            }
            if (!theirs.contains(t)) {
                throw BusinessException.badRequest("One of the clients you picked no longer exists. Refresh the list.");
            }
            out.add(t);
        }
        return List.copyOf(out);
    }

    /** One of the caller's own team members (anything else answers "no longer exists", not "not yours"). */
    private Users requireMember(AuthUser va, String id) {
        Users u = id == null || id.isBlank() ? null : users.findById(id.trim()).orElse(null);
        if (u == null || !u.memberRole() || u.removed() || va.vaId() == null || !va.vaId().equals(u.getVaId())) {
            throw BusinessException.notFound(GONE);
        }
        return u;
    }

    private static Query idQuery(String id) {
        return new Query(Criteria.where("_id").is(id));
    }

    static String cleanTitle(String title) {
        String t = title == null ? "" : title.trim().replaceAll("\\s+", " ");
        if (t.length() > 60) {
            throw BusinessException.badRequest("Use at most 60 characters for the job title.");
        }
        return t.isEmpty() ? null : t;
    }

    private static String cleanPhone(String phone) {
        String p = phone == null ? "" : phone.trim();
        if (p.length() > 25) {
            throw BusinessException.badRequest("Use at most 25 characters for the phone number.");
        }
        return p.isEmpty() ? null : p;
    }
}
