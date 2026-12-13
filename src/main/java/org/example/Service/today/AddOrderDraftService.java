package org.example.Service.today;

import org.example.common.BusinessException;
import org.example.entity.AddOrderDraft;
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

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Unsaved Add-order forms, one per user and client, kept for {@link #KEEP} after the last change. Only the user who
 * typed it sees it.
 */
@Service
public class AddOrderDraftService {

    private static final Logger LOG = LoggerFactory.getLogger(AddOrderDraftService.class);
    public static final String COLLECTION = "add_order_drafts";
    public static final Duration KEEP = Duration.ofHours(24);
    public static final int MAX_DRAFT = 20_000;

    private final MongoTemplate mongo;
    private final ClientRepository clients;

    public AddOrderDraftService(MongoTemplate mongo, ClientRepository clients) {
        this.mongo = mongo;
        this.clients = clients;
    }

    public record DraftView(String clientId, String draft, Instant savedAt) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        try {
            mongo.indexOps(COLLECTION).ensureIndex(new Index().on("userId", Sort.Direction.ASC).on("clientId", Sort.Direction.ASC).unique().named("aod_user_client_unique"));
            mongo.indexOps(COLLECTION).ensureIndex(new Index().on("expiresAt", Sort.Direction.ASC).expire(0, TimeUnit.SECONDS).named("aod_ttl"));
            mongo.indexOps(COLLECTION).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).named("aod_client"));
        } catch (Exception e) {
            LOG.error("Add-order draft indexes couldn't be created", e);
        }
    }

    /** The user's drafts that haven't expired (Mongo's clean-up runs about once a minute, so expiry is checked here too). */
    public List<DraftView> list(String userId) {
        Query q = new Query(Criteria.where("userId").is(userId).and("expiresAt").gt(new Date()));
        return mongo.find(q, AddOrderDraft.class, COLLECTION).stream()
                .map(d -> new DraftView(d.getClientId(), d.getDraft(), d.getSavedAt()))
                .toList();
    }

    public DraftView save(String userId, String clientId, String draft) {
        String cid = requireClient(clientId);
        if (draft == null || draft.isBlank()) {
            delete(userId, cid);
            return new DraftView(cid, null, null);
        }
        String text = draft.trim();
        if (text.length() > MAX_DRAFT) {
            throw BusinessException.badRequest("This draft is too long to keep.");
        }
        if (!text.startsWith("{") || !text.endsWith("}")) {
            throw BusinessException.badRequest("This draft can't be read.");
        }
        Instant now = Instant.now();
        AddOrderDraft saved = mongo.findAndModify(
                new Query(Criteria.where("userId").is(userId).and("clientId").is(cid)),
                new Update().set("draft", text).set("savedAt", now).set("expiresAt", Date.from(now.plus(KEEP))),
                FindAndModifyOptions.options().upsert(true).returnNew(true), AddOrderDraft.class, COLLECTION);
        return new DraftView(cid, saved.getDraft(), saved.getSavedAt());
    }

    public void delete(String userId, String clientId) {
        String cid = clientId == null ? "" : clientId.trim();
        if (cid.isEmpty()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        mongo.remove(new Query(Criteria.where("userId").is(userId).and("clientId").is(cid)), COLLECTION);
    }

    /** Client deleted: drafts for it go too. */
    public void deleteForClient(String clientId) {
        if (clientId != null) {
            mongo.remove(new Query(Criteria.where("clientId").is(clientId)), COLLECTION);
        }
    }

    /** User deleted: their drafts go too. */
    public void deleteForUser(String userId) {
        if (userId != null) {
            mongo.remove(new Query(Criteria.where("userId").is(userId)), COLLECTION);
        }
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
