package org.example.Service.clientsheet;

import org.example.common.BusinessException;
import org.example.entity.Client;
import org.example.entity.ClientSheetLayout;
import org.example.entity.ClientSheetLayout.Sheet;
import org.example.entity.ClientSheetSettings;
import org.example.repository.ClientRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Saved layouts of the Client Excel Sheet (Clients overview → Excel). Each client keeps its own layout so the user or
 * VA sets it once. "Use for all clients" copies a layout to every client of the user and makes it the user's default,
 * which clients without their own layout (also new ones) use. Saves are checked against the revision the user started
 * from, so two tabs / VAs can't silently overwrite each other.
 */
@Service
public class ClientSheetService {

    private static final Logger LOG = LoggerFactory.getLogger(ClientSheetService.class);
    private static final String COLLECTION = "client_sheet_layouts";

    public static final int MAX_SHEETS = 12;
    public static final int MAX_COLUMNS = 120;
    public static final int MAX_SHEET_NAME = 31;
    public static final int MAX_CUSTOM_YEARS = 10;
    public static final Set<String> PERIODS = Set.of("this_month", "last_month", "30", "90", "this_year", "all", "custom");
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_.-]{1,40}$");
    /** Characters Excel doesn't allow in a sheet (tab) name. */
    private static final Pattern BAD_NAME_CHARS = Pattern.compile("[\\[\\]:*?/\\\\]");

    /** Where the layout came from: the client's own, the user's default, or nothing saved yet. */
    public enum Source { CLIENT, DEFAULT, NONE }

    /**
     * What the dialog needs. revision belongs to the client's own layout (0 when it has none) and goes back on save.
     * appliedTo: other clients that received the layout through "use for all clients" in this save.
     */
    public record View(String clientId, String clientName, ClientSheetLayout layout, Source source, long revision,
                       Instant updatedAt, boolean hasUserDefault, int clientCount, int appliedTo) {
    }

    private final ClientRepository clients;
    private final MongoTemplate mongo;

    public ClientSheetService(ClientRepository clients, MongoTemplate mongo) {
        this.clients = clients;
        this.mongo = mongo;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        try {
            mongo.indexOps(COLLECTION).ensureIndex(new Index().on("ownerKey", Sort.Direction.ASC).unique().named("csl_owner_unique"));
            mongo.indexOps(COLLECTION).ensureIndex(new Index().on("userId", Sort.Direction.ASC).named("csl_user"));
        } catch (Exception e) {
            LOG.error("Client sheet layout indexes couldn't be created", e);
        }
    }

    static String clientKey(String clientId) {
        return "client:" + clientId;
    }

    static String userKey(String userId) {
        return "user:" + userId;
    }

    // ---------------------------------------------------------------- read

    public View get(String clientId) {
        Client c = requireClient(clientId);
        return view(c, 0);
    }

    // ---------------------------------------------------------------- write

    /**
     * Saves the client's layout. {@code revision} = the revision the dialog loaded (0 when the client had none);
     * null skips the check. With applyToAll the same layout goes to every client of the user and becomes the default.
     */
    public View save(String clientId, ClientSheetLayout input, Long revision, boolean applyToAll) {
        Client c = requireClient(clientId);
        ClientSheetLayout layout = normalize(input);
        writeOwn(c, layout, revision);
        int applied = 0;
        String userId = blankToNull(c.getUserId());
        if (applyToAll && userId != null) {
            // One round trip, however many clients the user has.
            Instant now = Instant.now();
            BulkOperations bulk = mongo.bulkOps(BulkOperations.BulkMode.UNORDERED, ClientSheetSettings.class, COLLECTION);
            bulk.upsert(ownerQuery(userKey(userId)), copyUpdate(userId, null, layout, c.getId(), now));
            for (Client other : clients.findByUserId(userId)) {
                if (other.getId() == null || other.getId().equals(c.getId())) {
                    continue;
                }
                bulk.upsert(ownerQuery(clientKey(other.getId())), copyUpdate(userId, other.getId(), layout, c.getId(), now));
                applied++;
            }
            bulk.execute();
        }
        return view(c, applied);
    }

    /** Forgets the client's own layout: it uses the user's default (or the suggested layout) again. */
    public View reset(String clientId, Long revision) {
        Client c = requireClient(clientId);
        ClientSheetSettings own = find(clientKey(c.getId()));
        if (own != null) {
            if (revision != null && revision != own.getRevision()) {
                throw conflict();
            }
            mongo.remove(new Query(Criteria.where("_id").is(own.getId())), ClientSheetSettings.class, COLLECTION);
        }
        return view(c, 0);
    }

    /** The client was deleted: its own layout goes too (the user's default stays). */
    public void deleteForClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return;
        }
        try {
            mongo.remove(new Query(Criteria.where("ownerKey").is(clientKey(clientId.trim()))), ClientSheetSettings.class, COLLECTION);
        } catch (Exception e) {
            LOG.warn("Client sheet layout of deleted client {} couldn't be removed", clientId, e);
        }
    }

    private void writeOwn(Client c, ClientSheetLayout layout, Long revision) {
        String key = clientKey(c.getId());
        ClientSheetSettings current = find(key);
        long currentRevision = current == null ? 0 : current.getRevision();
        if (revision != null && revision != currentRevision) {
            throw conflict();
        }
        Instant now = Instant.now();
        if (current == null) {
            ClientSheetSettings s = new ClientSheetSettings();
            s.setOwnerKey(key);
            s.setUserId(blankToNull(c.getUserId()));
            s.setClientId(c.getId());
            s.setLayout(layout);
            s.setRevision(1);
            s.setCreatedAt(now);
            s.setUpdatedAt(now);
            try {
                mongo.insert(s, COLLECTION);
            } catch (DuplicateKeyException e) {
                throw BusinessException.conflict("This client's sheet layout was just saved somewhere else. The latest one has been loaded — check it and save again.");
            }
            return;
        }
        Query q = new Query(Criteria.where("_id").is(current.getId()).and("revision").is(currentRevision));
        Update u = new Update().set("layout", layout).set("revision", currentRevision + 1).set("updatedAt", now)
                .set("userId", blankToNull(c.getUserId())).unset("copiedFromClientId");
        if (mongo.findAndModify(q, u, FindAndModifyOptions.options().returnNew(true), ClientSheetSettings.class, COLLECTION) == null) {
            throw conflict();
        }
    }

    /** "Use for all clients": overwrites without a revision check (the user asked for it) and bumps the revision. */
    private static Update copyUpdate(String userId, String clientId, ClientSheetLayout layout, String fromClientId, Instant now) {
        return new Update().set("layout", layout).set("userId", userId).set("clientId", clientId)
                .set("copiedFromClientId", fromClientId).set("updatedAt", now).inc("revision", 1).setOnInsert("createdAt", now);
    }

    private static Query ownerQuery(String key) {
        return new Query(Criteria.where("ownerKey").is(key));
    }

    private View view(Client c, int applied) {
        String userId = blankToNull(c.getUserId());
        ClientSheetSettings own = find(clientKey(c.getId()));
        ClientSheetSettings def = userId == null ? null : find(userKey(userId));
        int count = userId == null ? 1 : Math.max(1, clients.findByUserId(userId).size());
        if (own != null && own.getLayout() != null) {
            return new View(c.getId(), c.getClientName(), safe(own.getLayout()), Source.CLIENT, own.getRevision(), own.getUpdatedAt(),
                    def != null, count, applied);
        }
        long rev = own == null ? 0 : own.getRevision();
        if (def != null && def.getLayout() != null) {
            return new View(c.getId(), c.getClientName(), safe(def.getLayout()), Source.DEFAULT, rev, def.getUpdatedAt(), true, count, applied);
        }
        return new View(c.getId(), c.getClientName(), null, Source.NONE, rev, null, false, count, applied);
    }

    /** A stored layout that no longer passes the checks is not sent (the dialog starts from the suggested one). */
    private ClientSheetLayout safe(ClientSheetLayout stored) {
        try {
            return normalize(stored);
        } catch (BusinessException e) {
            LOG.warn("Stored client sheet layout was invalid ({}); ignoring it", e.getMessage());
            return null;
        }
    }

    private ClientSheetSettings find(String ownerKey) {
        return mongo.findOne(new Query(Criteria.where("ownerKey").is(ownerKey)), ClientSheetSettings.class, COLLECTION);
    }

    private Client requireClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        return clients.findById(clientId.trim())
                .orElseThrow(() -> BusinessException.notFound("This client doesn't exist any more. Refresh the page and pick another client."));
    }

    private static BusinessException conflict() {
        return BusinessException.conflict("This client's sheet layout was changed in another tab or by another VA. "
                + "The latest one has been loaded — check it and save again.");
    }

    // ---------------------------------------------------------------- checks

    /** Cleans a layout and refuses one that can't be used, with a message the user can act on. */
    public static ClientSheetLayout normalize(ClientSheetLayout in) {
        if (in == null) {
            throw BusinessException.badRequest("Send the sheet layout to save.");
        }
        ClientSheetLayout out = new ClientSheetLayout();
        out.setVersion(Math.max(1, in.getVersion()));
        out.setTotalsRow(in.isTotalsRow());

        String period = in.getPeriod() == null ? "this_month" : in.getPeriod().trim().toLowerCase(Locale.ROOT);
        if (!PERIODS.contains(period)) {
            throw BusinessException.badRequest("Pick a period for the sheet (this month, last month, 30 or 90 days, this year, all time or your own dates).");
        }
        out.setPeriod(period);
        if ("custom".equals(period)) {
            LocalDate from = in.getFrom();
            LocalDate to = in.getTo();
            if (from == null || to == null) {
                throw BusinessException.badRequest("Pick both dates of your own period.");
            }
            if (to.isBefore(from)) {
                throw BusinessException.badRequest("The period ends before it starts. Swap the dates.");
            }
            if (from.plusYears(MAX_CUSTOM_YEARS).isBefore(to)) {
                throw BusinessException.badRequest("Your own period can be at most " + MAX_CUSTOM_YEARS + " years. Use \"All time\" instead.");
            }
            out.setFrom(from);
            out.setTo(to);
        }

        List<Sheet> sheets = in.getSheets() == null ? List.of() : in.getSheets();
        if (sheets.isEmpty()) {
            throw BusinessException.badRequest("The layout has no sheets.");
        }
        if (sheets.size() > MAX_SHEETS) {
            throw BusinessException.badRequest("A workbook can have at most " + MAX_SHEETS + " sheets.");
        }
        Set<String> keys = new HashSet<>();
        Set<String> names = new HashSet<>();
        boolean anyOn = false;
        for (Sheet s : sheets) {
            if (s == null) {
                continue;
            }
            String key = s.getKey() == null ? "" : s.getKey().trim();
            if (!KEY.matcher(key).matches()) {
                throw BusinessException.badRequest("A sheet in the layout has a name the app doesn't know. Reload the page and try again.");
            }
            if (!keys.add(key)) {
                throw BusinessException.badRequest("The same sheet is in the layout twice. Reload the page and try again.");
            }
            Sheet c = new Sheet();
            c.setKey(key);
            c.setOn(s.isOn());
            c.setName(cleanName(s.getName()));
            if (c.getName() != null && !names.add(c.getName().toLowerCase(Locale.ROOT))) {
                throw BusinessException.badRequest("Two sheets are called \"" + c.getName() + "\". Give each sheet its own name.");
            }
            c.setColumns(cleanKeys(s.getColumns(), "columns"));
            c.setKnown(cleanKeys(s.getKnown(), "columns"));
            if (c.isOn() && c.getColumns().isEmpty()) {
                throw BusinessException.badRequest("Tick at least one column in every sheet you include.");
            }
            anyOn |= c.isOn();
            out.getSheets().add(c);
        }
        if (!anyOn) {
            throw BusinessException.badRequest("Tick at least one sheet to include.");
        }
        return out;
    }

    private static String cleanName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.replaceAll("[\\u0000-\\u001f\\u007f]", " ").replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) {
            return null;
        }
        if (BAD_NAME_CHARS.matcher(name).find()) {
            throw BusinessException.badRequest("A sheet name can't contain [ ] : * ? / or \\ (Excel doesn't allow them).");
        }
        if (name.startsWith("'") || name.endsWith("'")) {
            throw BusinessException.badRequest("A sheet name can't start or end with an apostrophe (Excel doesn't allow it).");
        }
        if (name.length() > MAX_SHEET_NAME) {
            throw BusinessException.badRequest("A sheet name can be at most " + MAX_SHEET_NAME + " characters (Excel's limit).");
        }
        return name;
    }

    private static List<String> cleanKeys(List<String> raw, String what) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String k : raw) {
                if (k == null || k.isBlank()) {
                    continue;
                }
                String key = k.trim();
                if (!KEY.matcher(key).matches()) {
                    throw BusinessException.badRequest("The layout has " + what + " the app doesn't know. Reload the page and try again.");
                }
                out.add(key);
            }
        }
        if (out.size() > MAX_COLUMNS) {
            throw BusinessException.badRequest("A sheet can have at most " + MAX_COLUMNS + " columns.");
        }
        return new ArrayList<>(out);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
