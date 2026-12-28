package org.example.Service.dropship;

import org.example.common.BusinessException;
import org.example.entity.DropshipProfitFormula;
import org.example.entity.DropshipProfitRules;
import org.example.entity.DropshipProfitRules.ExtraCost;
import org.example.repository.ClientRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Per-client profit formulas: which order columns count, extra costs and (dropshipping only) what a refund loses.
 * One formula per client and {@link Scope}: dropshipping orders and stock orders are counted separately.
 * Saves are checked against the revision the user started from, so two tabs / VAs can't silently overwrite each other.
 * Saving a stock formula recalculates the profit stored on every stock order of the client.
 */
@Service
public class DropshipProfitFormulaService {

    private static final Logger LOG = LoggerFactory.getLogger(DropshipProfitFormulaService.class);

    public static final int MAX_EXTRA_COSTS = 5;
    public static final int MAX_LABEL = 40;
    public static final BigDecimal MAX_PERCENT = new BigDecimal("100");
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("100000");
    private static final Set<String> TYPES = Set.of(DropshipProfitRules.PERCENT, DropshipProfitRules.PER_ORDER, DropshipProfitRules.PER_UNIT);
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9_-]{1,24}$");

    /** Which orders the formula is for. Each has its own collection. */
    public enum Scope {
        DROPSHIP("dropship_profit_formulas", "dpf_client_unique"),
        STOCK("stock_profit_formulas", "spf_client_unique");

        private final String collection;
        private final String index;

        Scope(String collection, String index) {
            this.collection = collection;
            this.index = index;
        }

        public String collection() {
            return collection;
        }
    }

    /** Recalculates stored stock-order profit after the stock formula changed. Returns how many orders were updated. */
    public interface StockRecalculator {
        int recalculate(String clientId, DropshipProfitRules rules);
    }

    private final ClientRepository clients;
    private final MongoTemplate mongo;
    private final StockRecalculator recalculator;

    public DropshipProfitFormulaService(ClientRepository clients, MongoTemplate mongo, StockRecalculator recalculator) {
        this.clients = clients;
        this.mongo = mongo;
        this.recalculator = recalculator;
    }

    /**
     * What the page needs: the rules in force, whether they're the default, and the revision to send back on save.
     * recalculatedOrders: stock orders whose profit was recalculated by this save (0 for dropshipping / no change).
     */
    public record View(String clientId, DropshipProfitRules rules, boolean isDefault, long revision, Instant updatedAt,
                       DropshipProfitRules previous, boolean hasPrevious, DropshipProfitRules defaults, int maxExtraCosts, int maxLabel,
                       String scope, int recalculatedOrders) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        for (Scope s : Scope.values()) {
            try {
                mongo.indexOps(s.collection).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).unique().named(s.index));
            } catch (Exception e) {
                LOG.error("Profit formula index for {} couldn't be created", s.collection, e);
            }
        }
    }

    // ---------------------------------------------------------------- dropshipping (kept for existing callers)

    public View get(String clientId) {
        return get(Scope.DROPSHIP, clientId);
    }

    public View save(String clientId, DropshipProfitRules input, Long revision) {
        return save(Scope.DROPSHIP, clientId, input, revision);
    }

    public View reset(String clientId, Long revision) {
        return reset(Scope.DROPSHIP, clientId, revision);
    }

    // ---------------------------------------------------------------- any scope

    public View get(Scope scope, String clientId) {
        String id = requireClient(clientId);
        return view(scope, id, find(scope, id), 0);
    }

    /**
     * Saves the formula. {@code revision} = the revision the user loaded (0 when there was none yet);
     * null skips the check (older pages).
     */
    public View save(Scope scope, String clientId, DropshipProfitRules input, Long revision) {
        String id = requireClient(clientId);
        if (input == null) {
            throw BusinessException.badRequest("Send the profit formula to save.");
        }
        DropshipProfitRules rules = normalize(scope, input);
        return write(scope, id, isDefault(rules) ? null : rules, revision);
    }

    /** Back to the default formula. The old one stays available for "Undo last change". */
    public View reset(Scope scope, String clientId, Long revision) {
        return write(scope, requireClient(clientId), null, revision);
    }

    /** The rules a client saved for this scope, or null when it uses the default. */
    public static DropshipProfitRules savedRules(MongoTemplate mongo, Scope scope, String clientId) {
        if (clientId == null) {
            return null;
        }
        DropshipProfitFormula f = mongo.findOne(new Query(Criteria.where("clientId").is(clientId)), DropshipProfitFormula.class, scope.collection);
        if (f == null || f.getRules() == null) {
            return null;
        }
        try {
            return normalize(scope, f.getRules());
        } catch (BusinessException e) {
            LOG.warn("Stored {} profit formula of client {} was invalid ({}); using the default", scope, clientId, e.getMessage());
            return defaults();
        }
    }

    private DropshipProfitFormula find(Scope scope, String clientId) {
        return mongo.findOne(new Query(Criteria.where("clientId").is(clientId)), DropshipProfitFormula.class, scope.collection);
    }

    private View write(Scope scope, String clientId, DropshipProfitRules rules, Long revision) {
        DropshipProfitFormula current = find(scope, clientId);
        long currentRevision = current == null ? 0 : current.getRevision();
        if (revision != null && revision != currentRevision) {
            throw BusinessException.conflict("This client's profit formula was changed in another tab or by another VA. "
                    + "The latest version has been loaded — check it and save again.");
        }
        DropshipProfitRules before = current == null ? null : current.getRules();
        if (Objects.equals(before, rules)) {
            return view(scope, clientId, current, 0); // nothing changed: no new revision, undo stays as it was
        }
        Instant now = Instant.now();
        DropshipProfitFormula saved;
        if (current == null) {
            DropshipProfitFormula f = new DropshipProfitFormula();
            f.setClientId(clientId);
            f.setRules(rules);
            f.setPrevious(null);
            f.setHasPrevious(true); // "undo" goes back to the default
            f.setRevision(1);
            f.setCreatedAt(now);
            f.setUpdatedAt(now);
            try {
                saved = mongo.insert(f, scope.collection);
            } catch (DuplicateKeyException e) {
                throw BusinessException.conflict("This client's profit formula was just saved somewhere else. Reload and try again.");
            }
        } else {
            Query q = new Query(Criteria.where("_id").is(current.getId()).and("revision").is(currentRevision));
            Update u = new Update().set("rules", rules).set("previous", before).set("hasPrevious", true)
                    .set("revision", currentRevision + 1).set("updatedAt", now);
            saved = mongo.findAndModify(q, u, FindAndModifyOptions.options().returnNew(true), DropshipProfitFormula.class, scope.collection);
            if (saved == null) {
                throw BusinessException.conflict("This client's profit formula was changed a moment ago. Reload and try again.");
            }
        }
        int recalculated = scope == Scope.STOCK ? recalculator.recalculate(clientId, rules == null ? defaults() : rules) : 0;
        return view(scope, clientId, saved, recalculated);
    }

    /** Client deleted: its formulas go too. */
    public void deleteForClient(String clientId) {
        if (clientId == null) {
            return;
        }
        for (Scope s : Scope.values()) {
            mongo.remove(new Query(Criteria.where("clientId").is(clientId)), s.collection);
        }
    }

    private View view(Scope scope, String clientId, DropshipProfitFormula f, int recalculated) {
        DropshipProfitRules rules = f == null || f.getRules() == null ? defaults() : normalizeQuietly(scope, f.getRules());
        boolean hasPrevious = f != null && f.isHasPrevious();
        DropshipProfitRules previous = !hasPrevious ? null : f.getPrevious() == null ? defaults() : normalizeQuietly(scope, f.getPrevious());
        return new View(clientId, rules, isDefault(rules), f == null ? 0 : f.getRevision(), f == null ? null : f.getUpdatedAt(),
                previous, hasPrevious, defaults(), MAX_EXTRA_COSTS, MAX_LABEL, scope.name(), recalculated);
    }

    // ================================================================ rules

    public static DropshipProfitRules defaults() {
        return new DropshipProfitRules();
    }

    public static boolean isDefault(DropshipProfitRules r) {
        return defaults().equals(r);
    }

    public static DropshipProfitRules normalize(DropshipProfitRules in) {
        return normalize(Scope.DROPSHIP, in);
    }

    /**
     * Cleans and checks rules from the page. Throws 400 with a message the user can act on.
     * A refund can only lose a cost the formula subtracts in the first place.
     * Stock orders: the sale price already includes the buyer's shipping, and refunds are recorded in detail on each
     * order, so "shipping paid by buyer" and the refund choices don't apply and are kept at their defaults.
     */
    public static DropshipProfitRules normalize(Scope scope, DropshipProfitRules in) {
        DropshipProfitRules r = new DropshipProfitRules();
        boolean stock = scope == Scope.STOCK;
        r.setIncludeShippingCharged(stock || in.isIncludeShippingCharged());
        if (in.getDeduct() != null) {
            r.setDeduct(in.getDeduct());
        }
        List<ExtraCost> extras = in.getExtraCosts() == null ? List.of() : in.getExtraCosts();
        if (extras.size() > MAX_EXTRA_COSTS) {
            throw BusinessException.badRequest("Add at most " + MAX_EXTRA_COSTS + " extra costs.");
        }
        Set<String> labels = new HashSet<>();
        Set<String> ids = new HashSet<>();
        List<ExtraCost> clean = new ArrayList<>();
        for (int i = 0; i < extras.size(); i++) {
            ExtraCost e = extras.get(i);
            String n = "Extra cost " + (i + 1);
            if (e == null) {
                throw BusinessException.badRequest(n + " is empty.");
            }
            String label = e.getLabel() == null ? "" : e.getLabel().replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
            if (label.isEmpty()) {
                throw BusinessException.badRequest(n + " needs a name, e.g. \"Promoted listing\".");
            }
            if (label.length() > MAX_LABEL) {
                throw BusinessException.badRequest("Keep the name of \"" + label.substring(0, 20) + "…\" under " + MAX_LABEL + " characters.");
            }
            if (!labels.add(label.toLowerCase(Locale.ROOT))) {
                throw BusinessException.badRequest("Two extra costs are called \"" + label + "\". Give each one its own name.");
            }
            String type = e.getType() == null ? "" : e.getType().trim();
            if (!TYPES.contains(type)) {
                throw BusinessException.badRequest("Choose how \"" + label + "\" is charged: % of sale, per order or per unit.");
            }
            BigDecimal v = e.getValue();
            if (v == null || v.signum() <= 0) {
                throw BusinessException.badRequest("Enter an amount above 0 for \"" + label + "\".");
            }
            if (DropshipProfitRules.PERCENT.equals(type) && v.compareTo(MAX_PERCENT) > 0) {
                throw BusinessException.badRequest("\"" + label + "\" can be at most 100% of the sale.");
            }
            if (v.compareTo(MAX_AMOUNT) > 0) {
                throw BusinessException.badRequest("\"" + label + "\" looks too high — check the amount.");
            }
            String id = e.getId() != null && ID.matcher(e.getId()).matches() && !ids.contains(e.getId()) ? e.getId()
                    : UUID.randomUUID().toString().substring(0, 8);
            ids.add(id);
            ExtraCost c = new ExtraCost();
            c.setId(id);
            c.setLabel(label);
            c.setType(type);
            c.setValue(v.setScale(2, RoundingMode.HALF_UP));
            clean.add(c);
        }
        r.setExtraCosts(clean);
        DropshipProfitRules.RefundLosses lost = stock || in.getRefundLosses() == null ? new DropshipProfitRules.RefundLosses() : in.getRefundLosses();
        DropshipProfitRules.RefundLosses fixed = new DropshipProfitRules.RefundLosses();
        fixed.setProductCost(lost.isProductCost() && r.getDeduct().isProductCost());
        fixed.setShippingCost(lost.isShippingCost() && r.getDeduct().isShippingCost());
        fixed.setEbayFees(lost.isEbayFees() && r.getDeduct().isEbayFees());
        fixed.setAdFees(lost.isAdFees() && r.getDeduct().isAdFees());
        fixed.setVat(lost.isVat() && r.getDeduct().isVat());
        fixed.setOtherCharges(lost.isOtherCharges() && r.getDeduct().isOtherCharges());
        fixed.setExtraCosts(lost.isExtraCosts() && !clean.isEmpty());
        r.setRefundLosses(fixed);
        return r;
    }

    /** Stored rules saved by an older version: repair instead of failing the page. */
    private static DropshipProfitRules normalizeQuietly(Scope scope, DropshipProfitRules r) {
        try {
            return normalize(scope, r);
        } catch (BusinessException e) {
            LOG.warn("Stored profit formula was invalid ({}); using the default", e.getMessage());
            return defaults();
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
