package org.example.Service.team;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.BusinessException;
import org.example.config.access.HiddenFieldsModule;
import org.example.entity.ActivityEntry;
import org.example.entity.ActivityEntry.Change;
import org.example.entity.Client;
import org.example.entity.Users;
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
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The activity log of a VA's workspace (My team → Activity): who added, changed, deleted or restored what, with
 * the changed fields ("Sale price: £26.00 → £20.00"). Written by the services as things happen; never stops the
 * work itself when writing fails. Entries older than a year are removed.
 */
@Service
public class ActivityService {

    private static final Logger LOG = LoggerFactory.getLogger(ActivityService.class);
    public static final String COLLECTION = "team_activity";
    static final Duration KEEP = Duration.ofDays(365);
    static final int PAGE = 50;

    public static final String DROPSHIP = "DROPSHIP";
    public static final String STOCK = "STOCK";
    public static final String PURCHASES = "PURCHASES";
    public static final String ITEMS = "ITEMS";
    public static final String CLIENTS = "CLIENTS";
    public static final String TEAM = "TEAM";

    private final MongoTemplate mongo;
    private final ClientRepository clients;

    public ActivityService(MongoTemplate mongo, ClientRepository clients) {
        this.mongo = mongo;
        this.clients = clients;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void indexes() {
        try {
            mongo.indexOps(COLLECTION).ensureIndex(new Index().on("vaId", Sort.Direction.ASC).on("at", Sort.Direction.DESC).named("act_va_at"));
        } catch (RuntimeException e) {
            LOG.warn("Could not create the activity index: {}", e.getMessage());
        }
    }

    // ================================================================ writing

    /** Records what the signed-in caller just did. Nothing happens without a caller (scheduled jobs, start-up). */
    public void record(String clientId, String area, String action, String summary, List<Change> changes, String ref) {
        AuthUser who = HiddenFieldsModule.caller();
        if (who == null || who.vaId() == null) {
            return;
        }
        try {
            ActivityEntry e = new ActivityEntry();
            e.setVaId(who.vaId());
            e.setAt(Instant.now());
            e.setUserId(who.id());
            e.setUserName(who.name());
            e.setUserRole(who.role());
            e.setClientId(clientId);
            if (clientId != null) {
                e.setClientName(clients.findById(clientId).map(Client::getClientName).orElse(null));
            }
            e.setArea(area);
            e.setAction(action);
            e.setSummary(summary);
            e.setChanges(changes == null ? new ArrayList<>() : new ArrayList<>(changes));
            e.setRef(ref);
            mongo.insert(e, COLLECTION);
        } catch (RuntimeException ex) {
            LOG.warn("Could not write the activity log ({} {}): {}", area, action, ex.getMessage());
        }
    }

    public void record(String clientId, String area, String action, String summary, String ref) {
        record(clientId, area, action, summary, List.of(), ref);
    }

    /** The fields whose text differs, in the order of {@code after}. */
    public static List<Change> diff(Map<String, String> before, Map<String, String> after) {
        List<Change> out = new ArrayList<>();
        for (Map.Entry<String, String> a : after.entrySet()) {
            String was = before.get(a.getKey());
            if (!Objects.equals(blankToNull(was), blankToNull(a.getValue()))) {
                out.add(new Change(a.getKey(), blankToDash(was), blankToDash(a.getValue())));
            }
        }
        return out;
    }

    /** A builder for the field map of a record, values as people read them. */
    public static Fields fields(String currency) {
        return new Fields(currency);
    }

    public static final class Fields {
        private final Map<String, String> map = new LinkedHashMap<>();
        private final String currency;

        private Fields(String currency) {
            this.currency = currency;
        }

        public Fields text(String label, Object v) {
            map.put(label, v == null ? null : v.toString().trim());
            return this;
        }

        public Fields money(String label, BigDecimal v) {
            map.put(label, v == null ? null : ActivityService.money(v, currency));
            return this;
        }

        public Map<String, String> map() {
            return map;
        }
    }

    public static String money(BigDecimal v, String currency) {
        if (v == null) {
            return null;
        }
        String c = currency == null ? "" : currency.trim().toUpperCase();
        String sym = switch (c) {
            case "USD", "AUD", "CAD" -> "$";
            case "GBP" -> "£";
            case "EUR" -> "€";
            case "" -> "";
            default -> c + " ";
        };
        BigDecimal s = v.setScale(2, RoundingMode.HALF_UP);
        return (s.signum() < 0 ? "−" + sym + s.negate().toPlainString() : sym + s.toPlainString());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String blankToDash(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }

    // ================================================================ reading (the VA)

    public record Person(String id, String name, String role, boolean removed) {
    }

    public record Page(List<ActivityEntry> entries, boolean hasMore, List<Person> people) {
    }

    /**
     * The workspace's log, newest first, 50 at a time ({@code before}: the time of the last entry already shown).
     * Filters: one person, one client, one area, a date range (in the caller's zone).
     */
    public Page list(AuthUser va, String userId, String clientId, String area, LocalDate from, LocalDate to, Instant before, String zone) {
        if (from != null && to != null && to.isBefore(from)) {
            throw BusinessException.badRequest("The end date is before the start date.");
        }
        ZoneId z = zoneOf(zone);
        Criteria c = Criteria.where("vaId").is(va.vaId());
        if (notBlank(userId)) {
            c = c.and("userId").is(userId.trim());
        }
        if (notBlank(clientId)) {
            c = c.and("clientId").is(clientId.trim());
        }
        if (notBlank(area)) {
            c = c.and("area").is(area.trim().toUpperCase());
        }
        Criteria time = null;
        if (from != null) {
            time = Criteria.where("at").gte(from.atStartOfDay(z).toInstant());
        }
        Instant end = to == null ? null : to.plusDays(1).atStartOfDay(z).toInstant();
        if (before != null && (end == null || before.isBefore(end))) {
            end = before;
        }
        if (end != null) {
            time = time == null ? Criteria.where("at").lt(end) : time.lt(end);
        }
        Query q = new Query(time == null ? c : new Criteria().andOperator(c, time))
                .with(Sort.by(Sort.Direction.DESC, "at")).limit(PAGE + 1);
        List<ActivityEntry> found = mongo.find(q, ActivityEntry.class, COLLECTION);
        boolean more = found.size() > PAGE;
        return new Page(more ? found.subList(0, PAGE) : found, more, people(va));
    }

    /** Everyone who can appear in the log: the VA and every member, removed ones too (their entries stay). */
    private List<Person> people(AuthUser va) {
        List<Person> out = new ArrayList<>();
        Users me = mongo.findById(va.vaId(), Users.class, "user");
        if (me != null) {
            out.add(new Person(me.getId(), me.getName(), me.ownerRole() ? Users.ROLE_OWNER : Users.ROLE_VA, false));
        }
        Query q = new Query(Criteria.where("vaId").is(va.vaId()).and("role").is(Users.ROLE_MEMBER)).with(Sort.by("name"));
        for (Users u : mongo.find(q, Users.class, "user")) {
            out.add(new Person(u.getId(), u.getName(), Users.ROLE_MEMBER, u.removed()));
        }
        return out;
    }

    @Scheduled(cron = "${app.activity.purge-cron:0 20 3 * * *}")
    public void purge() {
        try {
            long n = mongo.remove(new Query(Criteria.where("at").lt(Instant.now().minus(KEEP))), COLLECTION).getDeletedCount();
            if (n > 0) {
                LOG.info("Removed {} activity entries older than a year", n);
            }
        } catch (RuntimeException e) {
            LOG.warn("Activity clean-up failed: {}", e.getMessage());
        }
    }

    static ZoneId zoneOf(String zone) {
        try {
            return zone == null || zone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(zone.trim());
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
