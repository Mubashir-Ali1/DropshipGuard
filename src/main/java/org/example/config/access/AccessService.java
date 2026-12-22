package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.AuthException;
import org.example.config.access.Access.Kind;
import org.example.entity.Client;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProduct;
import org.example.entity.Item;
import org.example.entity.PurchaseOrder;
import org.example.entity.SalesOrder;
import org.example.entity.StockAlert;
import org.example.entity.StockBatch;
import org.example.entity.TrackedProduct;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Optional;

/**
 * Decides whether a signed-in user may touch a client's data. The owner may touch everything; a VA only the clients
 * they own (and every record of those clients); a team member only the clients of their VA they were given.
 */
@Service
public class AccessService {

    /** Request parameter / path variable names that point to a client's data, and what they point to. */
    public static final Map<String, Kind> PARAMS = Map.of(
            "clientId", Kind.CLIENT,
            "orderId", Kind.SALES_ORDER,
            "itemId", Kind.ITEM,
            "batchId", Kind.BATCH,
            "alertId", Kind.ALERT,
            "productId", Kind.DROPSHIP_PRODUCT);

    static final String NOT_YOURS_CLIENT = "This client belongs to someone else.";
    static final String NOT_YOURS_RECORD = "This belongs to another account's client.";
    static final String NOT_GIVEN = "You don't have access to this client. Ask your VA.";

    private final MongoTemplate mongo;

    public AccessService(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /**
     * Refuses (403) when {@code id} names a record of a client the user doesn't own. A blank id or an unknown record
     * is let through: the endpoint answers that itself ("choose a client", "not found").
     */
    public void check(AuthUser user, Kind kind, String id) {
        if (user == null) {
            throw AuthException.unauthorized("Please sign in.");
        }
        if (user.owner() || kind == null || kind == Kind.NONE || id == null || id.isBlank()) {
            return;
        }
        String key = id.trim();
        String clientId;
        if (kind == Kind.CLIENT) {
            clientId = key;
        } else {
            Optional<String> owner = clientOf(kind, key);
            if (owner.isEmpty()) {
                return;
            }
            clientId = owner.get();
            if (clientId.isBlank()) {
                throw AuthException.forbidden(NOT_YOURS_RECORD);
            }
        }
        Client c = findClient(clientId);
        if (c == null) {
            if (kind == Kind.CLIENT) {
                return;
            }
            // The record's client is gone: nobody but the owner gets at it.
            throw AuthException.forbidden(NOT_YOURS_RECORD);
        }
        // A team member works in their VA's business, and only on the clients the VA gave them.
        String business = user.member() ? user.vaId() : user.id();
        if (c.getUserId() == null || business == null || !c.getUserId().equals(business) || !user.seesClient(clientId)) {
            throw AuthException.forbidden(user.member() ? NOT_GIVEN : kind == Kind.CLIENT ? NOT_YOURS_CLIENT : NOT_YOURS_RECORD);
        }
    }

    /** The client of a record: empty when there is no such record, "" when it has no client. */
    Optional<String> clientOf(Kind kind, String id) {
        String cid = switch (kind) {
            case SALES_ORDER -> one(id, SalesOrder.class, SalesOrder::getClientId);
            case ITEM -> one(id, Item.class, Item::getClientId);
            case BATCH -> one(id, StockBatch.class, StockBatch::getClientId);
            case ALERT -> one(id, StockAlert.class, StockAlert::getClientId);
            case PURCHASE_ORDER -> one(id, PurchaseOrder.class, PurchaseOrder::getClientId);
            case TRACKER -> one(id, TrackedProduct.class, TrackedProduct::getClientId);
            case DROPSHIP_ORDER -> one(id, DropshipOrder.class, DropshipOrder::getClientId);
            case DROPSHIP_PRODUCT -> one(id, DropshipProduct.class, DropshipProduct::getClientId);
            default -> throw new IllegalArgumentException("No records of kind " + kind);
        };
        return Optional.ofNullable(cid);
    }

    /** Reads only the client id of one record (the entity's own id mapping turns the text id into an ObjectId). */
    private <T> String one(String id, Class<T> type, java.util.function.Function<T, String> clientIdOf) {
        Query q = Query.query(Criteria.where("_id").is(id));
        q.fields().include("clientId");
        T found = mongo.findOne(q, type);
        if (found == null) {
            return null;
        }
        String cid = clientIdOf.apply(found);
        return cid == null ? "" : cid;
    }

    private Client findClient(String clientId) {
        Query q = Query.query(Criteria.where("_id").is(clientId));
        q.fields().include("userId");
        return mongo.findOne(q, Client.class);
    }
}
