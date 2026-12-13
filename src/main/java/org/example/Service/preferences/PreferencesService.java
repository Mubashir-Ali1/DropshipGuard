package org.example.Service.preferences;

import org.example.common.BusinessException;
import org.example.entity.ReportNote;
import org.example.entity.UserPreferences;
import org.example.repository.ClientRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What each user chose on the pages (kept per user, so it follows them to any computer) and the notes printed on a
 * client's reports (kept per client, so whoever opens the report sees the same note).
 */
@Service
public class PreferencesService {

    private static final Logger LOG = LoggerFactory.getLogger(PreferencesService.class);
    public static final String PREFS = "user_preferences";
    public static final String NOTES = "report_notes";

    public static final int MAX_KEYS = 100;
    public static final int MAX_VALUE = 4000;
    public static final int MAX_NOTE = 800;
    public static final Set<String> NOTE_KINDS = Set.of("client", "orders");
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9._-]{1,80}$");

    private final MongoTemplate mongo;
    private final ClientRepository clients;

    public PreferencesService(MongoTemplate mongo, ClientRepository clients) {
        this.mongo = mongo;
        this.clients = clients;
    }

    public record NoteView(String clientId, String kind, String note, Instant updatedAt) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        try {
            mongo.indexOps(NOTES).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("kind", Sort.Direction.ASC).unique().named("rn_client_kind_unique"));
        } catch (Exception e) {
            LOG.error("Report note index couldn't be created", e);
        }
    }

    // ================================================================ preferences

    public Map<String, String> get(String userId) {
        UserPreferences p = mongo.findById(userId, UserPreferences.class, PREFS);
        Map<String, String> out = new LinkedHashMap<>();
        if (p != null && p.getItems() != null) {
            p.getItems().forEach(i -> { if (i.getKey() != null && i.getValue() != null) out.put(i.getKey(), i.getValue()); });
        }
        return out;
    }

    /** Saves the given choices; a null or empty value removes it. Returns all of the user's choices. */
    public Map<String, String> update(String userId, Map<String, String> changes) {
        if (changes == null || changes.isEmpty()) {
            return get(userId);
        }
        if (changes.size() > MAX_KEYS) {
            throw BusinessException.badRequest("Too many settings at once.");
        }
        for (Map.Entry<String, String> e : changes.entrySet()) {
            if (e.getKey() == null || !KEY.matcher(e.getKey()).matches()) {
                throw BusinessException.badRequest("Unknown setting name.");
            }
            if (e.getValue() != null && e.getValue().length() > MAX_VALUE) {
                throw BusinessException.badRequest("The setting \"" + e.getKey() + "\" is too long to save.");
            }
        }
        Map<String, String> all = get(userId);
        changes.forEach((k, v) -> {
            if (v == null || v.isEmpty()) {
                all.remove(k);
            } else {
                all.put(k, v);
            }
        });
        if (all.size() > MAX_KEYS) {
            throw BusinessException.badRequest("Too many settings saved.");
        }
        List<UserPreferences.Item> items = new ArrayList<>();
        all.forEach((k, v) -> items.add(new UserPreferences.Item(k, v)));
        mongo.upsert(new Query(Criteria.where("_id").is(userId)), new Update().set("items", items).set("updatedAt", Instant.now()), PREFS);
        return all;
    }

    /** User deleted: their choices go too. */
    public void deleteForUser(String userId) {
        if (userId != null) {
            mongo.remove(new Query(Criteria.where("_id").is(userId)), PREFS);
        }
    }

    // ================================================================ report notes

    public NoteView getNote(String clientId, String kind) {
        String cid = requireClient(clientId);
        String k = kind(kind);
        ReportNote n = mongo.findOne(new Query(Criteria.where("clientId").is(cid).and("kind").is(k)), ReportNote.class, NOTES);
        return new NoteView(cid, k, n == null ? "" : n.getNote(), n == null ? null : n.getUpdatedAt());
    }

    public NoteView saveNote(String clientId, String kind, String note, String userId) {
        String cid = requireClient(clientId);
        String k = kind(kind);
        String text = note == null ? "" : note.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").strip();
        if (text.length() > MAX_NOTE) {
            throw BusinessException.badRequest("Keep the note under " + MAX_NOTE + " characters.");
        }
        Query q = new Query(Criteria.where("clientId").is(cid).and("kind").is(k));
        if (text.isEmpty()) {
            mongo.remove(q, NOTES);
            return new NoteView(cid, k, "", null);
        }
        ReportNote saved = mongo.findAndModify(q, new Update().set("note", text).set("updatedAt", Instant.now()).set("updatedBy", userId),
                FindAndModifyOptions.options().upsert(true).returnNew(true), ReportNote.class, NOTES);
        return new NoteView(cid, k, saved.getNote(), saved.getUpdatedAt());
    }

    /** Client deleted: its report notes go too. */
    public void deleteForClient(String clientId) {
        if (clientId != null) {
            mongo.remove(new Query(Criteria.where("clientId").is(clientId)), NOTES);
        }
    }

    private static String kind(String kind) {
        String k = kind == null ? "" : kind.trim().toLowerCase();
        if (!NOTE_KINDS.contains(k)) {
            throw BusinessException.badRequest("Say which report the note is for: client or orders.");
        }
        return k;
    }

    private String requireClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        String id = clientId.trim();
        if (!clients.existsById(id)) {
            throw BusinessException.notFound("This client doesn't exist any more. Pick another client.");
        }
        return id;
    }
}
