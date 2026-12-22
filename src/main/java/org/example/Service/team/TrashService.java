package org.example.Service.team;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.BusinessException;
import org.example.config.access.HiddenFieldsModule;
import org.example.entity.Client;
import org.example.entity.TrashItem;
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

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The Trash of a VA's workspace: deleted dropshipping orders, stock orders and purchases stay here 30 days, and the
 * VA can bring them back (My team → Trash). Whoever deletes (the VA or a member), it lands here.
 */
@Service
public class TrashService {

    private static final Logger LOG = LoggerFactory.getLogger(TrashService.class);
    public static final Duration KEEP = Duration.ofDays(30);
    static final String GONE = "This is no longer in the Trash (restored, deleted for good or older than 30 days). Refresh the list.";

    private final MongoTemplate mongo;
    private final ClientRepository clients;

    public TrashService(MongoTemplate mongo, ClientRepository clients) {
        this.mongo = mongo;
        this.clients = clients;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void indexes() {
        try {
            mongo.indexOps(TrashItem.class).ensureIndex(new Index().on("vaId", Sort.Direction.ASC).on("deletedAt", Sort.Direction.DESC).named("trash_va"));
        } catch (RuntimeException e) {
            LOG.warn("Could not create the trash index: {}", e.getMessage());
        }
    }

    /** A Trash entry as the page shows it (without the stored record). */
    public record TrashView(String id, String kind, String clientId, String clientName, String label, String detail,
                            String deletedBy, String deletedByName, Instant deletedAt, Instant expiresAt, long daysLeft) {
    }

    /**
     * Keeps a copy of {@code record} (about to be deleted) for 30 days. The workspace is the client's VA, so the
     * VA sees it whoever deleted it.
     */
    public void put(String kind, String clientId, String label, String detail, Object record) {
        Client c = clientId == null ? null : clients.findById(clientId).orElse(null);
        if (c == null) {
            return;
        }
        AuthUser who = HiddenFieldsModule.caller();
        org.bson.Document data = new org.bson.Document();
        mongo.getConverter().write(record, data);
        TrashItem t = new TrashItem();
        t.setVaId(c.getUserId());
        t.setKind(kind);
        t.setClientId(clientId);
        t.setClientName(c.getClientName());
        t.setLabel(label);
        t.setDetail(detail);
        t.setDeletedBy(who == null ? null : who.id());
        t.setDeletedByName(who == null ? null : who.name());
        t.setDeletedAt(Instant.now());
        t.setExpiresAt(t.getDeletedAt().plus(KEEP));
        t.setData(data);
        mongo.insert(t);
    }

    public List<TrashView> list(AuthUser va) {
        Query q = new Query(Criteria.where("vaId").is(va.vaId()).and("expiresAt").gt(Instant.now()))
                .with(Sort.by(Sort.Direction.DESC, "deletedAt"));
        q.fields().exclude("data");
        return mongo.find(q, TrashItem.class).stream().map(TrashService::view).toList();
    }

    /** One entry of the caller's workspace, with its record (for restoring). */
    public TrashItem require(AuthUser va, String id) {
        TrashItem t = id == null || id.isBlank() ? null
                : mongo.findOne(new Query(Criteria.where("_id").is(id.trim()).and("vaId").is(va.vaId())), TrashItem.class);
        if (t == null || t.getExpiresAt() == null || !t.getExpiresAt().isAfter(Instant.now())) {
            throw BusinessException.notFound(GONE);
        }
        return t;
    }

    /** The stored record, read back into its class. */
    public <T> T read(TrashItem t, Class<T> type) {
        return mongo.getConverter().read(type, t.getData());
    }

    public void remove(TrashItem t) {
        mongo.remove(new Query(Criteria.where("_id").is(t.getId())), TrashItem.class);
    }

    public long empty(AuthUser va) {
        return mongo.remove(new Query(Criteria.where("vaId").is(va.vaId())), TrashItem.class).getDeletedCount();
    }

    @Scheduled(cron = "${app.trash.purge-cron:0 10 * * * *}")
    public void purge() {
        try {
            long n = mongo.remove(new Query(Criteria.where("expiresAt").lte(Instant.now())), TrashItem.class).getDeletedCount();
            if (n > 0) {
                LOG.info("Deleted {} Trash item(s) older than 30 days for good", n);
            }
        } catch (RuntimeException e) {
            LOG.warn("Trash clean-up failed: {}", e.getMessage());
        }
    }

    static TrashView view(TrashItem t) {
        long left = t.getExpiresAt() == null ? 0 : Math.max(0, (long) Math.ceil(Duration.between(Instant.now(), t.getExpiresAt()).toHours() / 24.0));
        return new TrashView(t.getId(), t.getKind(), t.getClientId(), t.getClientName(), t.getLabel(), t.getDetail(),
                t.getDeletedBy(), t.getDeletedByName(), t.getDeletedAt(), t.getExpiresAt(), left);
    }
}
