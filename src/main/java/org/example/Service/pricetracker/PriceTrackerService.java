package org.example.Service.pricetracker;

import org.example.Service.aliexpress.AliExpressRefParser;
import org.example.Service.aliexpress.AliExpressTokenService;
import org.example.Service.aliexpress.ShipToCountry;
import org.example.Service.aliexpress.SupplierProductService;
import org.example.Service.aliexpress.TargetCurrency;
import org.example.bean.response.SupplierProductView;
import org.example.common.BusinessException;
import org.example.config.AliExpressProperties;
import org.example.entity.Client;
import org.example.entity.PriceChanges;
import org.example.entity.PriceReading;
import org.example.entity.PriceSnapshot;
import org.example.entity.TrackedProduct;
import org.example.repository.ClientRepository;
import org.example.repository.PriceSnapshotRepository;
import org.example.repository.TrackedProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * Price tracker: clients add AliExpress products and keep every reading as history (price, stock, sales, rating,
 * delivery, store).
 *
 * <ul>
 *   <li><b>Auto-track</b>: at most {@code max-auto-per-client} (10) products per client are re-checked by the scheduler
 *       every 6/12/24 hours. Everything else is <b>manual</b>: checked only when the user presses "Check now".
 *       A VA with 10 clients can therefore auto-track 100 products.</li>
 *   <li>The limit holds even when two adds race: after saving, whoever turned auto-tracking on last gives the slot
 *       back (see {@link PriceTrackerMath#overLimit}).</li>
 *   <li>A failed check (AliExpress busy, not connected, …) keeps the last good reading and retries sooner,
 *       backing off to the normal interval.</li>
 *   <li>A product AliExpress stops selling is recorded as unavailable (history shows when), and keeps being checked
 *       in case it comes back.</li>
 *   <li>Readings that didn't change since the last saved one (e.g. "check now" twice) aren't stored twice.</li>
 * </ul>
 */
@Service
public class PriceTrackerService {

    private static final Logger LOG = LoggerFactory.getLogger(PriceTrackerService.class);
    private static final Duration LEASE = Duration.ofMinutes(10);
    private static final Duration MANUAL_MIN_GAP = Duration.ofMinutes(2);
    public static final int MAX_NOTE = 200;
    public static final BigDecimal MAX_TARGET = new BigDecimal("100000");

    private final TrackedProductRepository trackers;
    private final PriceSnapshotRepository snapshots;
    private final ClientRepository clients;
    private final SupplierProductService supplier;
    private final AliExpressTokenService tokenService;
    private final AliExpressProperties props;
    private final MongoTemplate mongo;
    private final int maxPerClient;
    private final int maxAutoPerClient;
    private final int maxHistory;

    public PriceTrackerService(TrackedProductRepository trackers, PriceSnapshotRepository snapshots, ClientRepository clients,
                               SupplierProductService supplier, AliExpressTokenService tokenService, AliExpressProperties props,
                               MongoTemplate mongo,
                               @Value("${app.price-tracker.max-per-client:200}") int maxPerClient,
                               @Value("${app.price-tracker.max-auto-per-client:10}") int maxAutoPerClient,
                               @Value("${app.price-tracker.max-history:1500}") int maxHistory) {
        this.trackers = trackers;
        this.snapshots = snapshots;
        this.clients = clients;
        this.supplier = supplier;
        this.tokenService = tokenService;
        this.props = props;
        this.mongo = mongo;
        this.maxPerClient = maxPerClient;
        this.maxAutoPerClient = Math.max(0, maxAutoPerClient);
        this.maxHistory = maxHistory;
    }

    public record Result(TrackedProduct tracker, String message, String tone) {
    }

    /** {@code swapped} = the product that was switched to manual to make room (null if none). */
    public record UpdateResult(TrackedProduct tracker, TrackedProduct swapped, String message) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureIndexes() {
        try {
            mongo.indexOps(TrackedProduct.class).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("productId", Sort.Direction.ASC)
                    .on("country", Sort.Direction.ASC).on("currency", Sort.Direction.ASC).unique().named("pt_client_product_unique"));
            try {
                mongo.indexOps(TrackedProduct.class).dropIndex("pt_due"); // was paused + nextCheckAt
            } catch (Exception ignored) {
                // not there
            }
            mongo.indexOps(TrackedProduct.class).ensureIndex(new Index().on("autoTrack", Sort.Direction.ASC).on("nextCheckAt", Sort.Direction.ASC)
                    .named("pt_auto_due"));
            mongo.indexOps(TrackedProduct.class).ensureIndex(new Index().on("clientId", Sort.Direction.ASC).on("autoTrack", Sort.Direction.ASC)
                    .named("pt_client_auto"));
            mongo.indexOps(PriceSnapshot.class).ensureIndex(new Index().on("trackerId", Sort.Direction.ASC).on("fetchedAt", Sort.Direction.DESC)
                    .named("ps_tracker_time"));
        } catch (Exception e) {
            LOG.error("Price tracker indexes couldn't be created", e);
        }
        try {
            migrateAutoTrack();
        } catch (Exception e) {
            LOG.error("Price tracker auto-track migration failed", e);
        }
    }

    /**
     * Trackers saved before auto/manual existed: not paused → auto, paused → manual. Then every client is held to the
     * auto-track limit (it may have been lowered): the products that got auto-tracking last become manual.
     */
    void migrateAutoTrack() {
        Instant now = Instant.now();
        int migrated = 0;
        for (TrackedProduct t : mongo.find(new Query(Criteria.where("autoTrack").is(null)), TrackedProduct.class)) {
            boolean auto = !t.isPaused();
            Update u = new Update().set("autoTrack", auto)
                    .set("autoSince", auto ? (t.getCreatedAt() != null ? t.getCreatedAt() : now) : null)
                    .set("nextCheckAt", auto ? (t.getNextCheckAt() != null ? t.getNextCheckAt() : now) : null);
            mongo.updateFirst(new Query(Criteria.where("_id").is(t.getId())), u, TrackedProduct.class);
            migrated++;
        }
        List<String> over = PriceTrackerMath.overLimit(mongo.find(new Query(Criteria.where("autoTrack").is(true)), TrackedProduct.class), maxAutoPerClient);
        if (!over.isEmpty()) {
            mongo.updateMulti(new Query(Criteria.where("_id").in(over)), manualUpdate(), TrackedProduct.class);
        }
        if (migrated > 0 || !over.isEmpty()) {
            LOG.info("Price tracker: {} tracker(s) given auto/manual mode, {} switched to manual to respect the limit of {} per client",
                    migrated, over.size(), maxAutoPerClient);
        }
    }

    public int maxPerClient() {
        return maxPerClient;
    }

    public int maxAutoPerClient() {
        return maxAutoPerClient;
    }

    public long autoCount(String clientId) {
        return trackers.countByClientIdAndAutoTrackTrue(clientId);
    }

    public boolean aliExpressConnected() {
        return tokenService.token().isPresent();
    }

    // ================================================================ list / add / change / delete

    public List<TrackedProduct> list(String clientId) {
        requireClient(clientId);
        return trackers.findByClientIdOrderByCreatedAtDesc(clientId);
    }

    /** autoTrack: true/null = auto if a slot is free (else added as manual, with a warning); false = manual. */
    public Result add(String clientId, String ref, Integer intervalHours, String country, String currency, BigDecimal targetPrice, String note,
                      Boolean autoTrack) {
        Client client = requireClient(clientId);
        String id = AliExpressRefParser.productId(ref);
        int interval = interval(intervalHours);
        if (trackers.countByClientId(clientId) >= maxPerClient) {
            throw BusinessException.conflict("You're already tracking " + maxPerClient + " products, the most allowed. Remove one first.");
        }
        ShipToCountry.Resolved shipTo = ShipToCountry.resolve(firstNonBlank(country, client.getClientCountry()), props.defaultCountryCode());
        TargetCurrency.Resolved cur = TargetCurrency.resolve(firstNonBlank(currency, client.getClientCurrency()), props.defaultCurrencyCode());
        findDuplicate(clientId, shipTo.code(), cur.code(), id).ifPresent(d -> {
            throw BusinessException.conflict("You're already tracking this product" + (d.getTitle() != null ? " (\"" + shorten(d.getTitle()) + "\")" : "") + ".");
        });

        TrackedProduct t = new TrackedProduct();
        t.setClientId(clientId);
        t.setProductId(id);
        t.setIdAliases(new ArrayList<>(List.of(id)));
        t.setSourceUrl(ref.trim().length() > 500 ? ref.trim().substring(0, 500) : ref.trim());
        t.setProductUrl("https://www.aliexpress.com/item/" + id + ".html");
        t.setCountry(shipTo.code());
        t.setCurrency(cur.code());
        t.setIntervalHours(interval);
        t.setTargetPrice(target(targetPrice));
        t.setNote(note(note));
        Instant now = Instant.now();
        boolean wantAuto = autoTrack == null || autoTrack;
        boolean full = wantAuto && autoCount(clientId) >= maxAutoPerClient;
        t.setCreatedAt(now);
        if (wantAuto && !full) {
            t.setAutoTrack(true);
            t.setAutoSince(now);
            // Not "now": the first check below runs straight away; the scheduler mustn't pick it up meanwhile.
            t.setNextCheckAt(now.plus(Duration.ofHours(interval)));
        } else {
            t.setAutoTrack(false);
        }
        if (shipTo.note() != null) {
            t.getSetupNotes().add(shipTo.note());
        }
        if (cur.note() != null) {
            t.getSetupNotes().add(cur.note());
        }
        try {
            t = trackers.save(t);
        } catch (DuplicateKeyException e) {
            throw BusinessException.conflict("You're already tracking this product.");
        }
        if (isAuto(t) && !keepsSlot(t)) {
            // Another add took the last slot at the same moment.
            t = setManual(t);
            full = true;
        }

        // First reading straight away, so the user sees the price now, not in 12 hours.
        try {
            Result r = check(t, PriceSnapshot.Source.INITIAL);
            if (r.tracker().getStatus() == TrackedProduct.Status.UNAVAILABLE && r.tracker().getCheckCount() <= 1
                    && r.tracker().getLatest() != null && r.tracker().getLatest().getPriceMin() == null) {
                // Never sold to this country: don't keep a tracker that can only ever say "unavailable".
                delete(clientId, t.getId());
                throw BusinessException.notFound("AliExpress doesn't offer this product for dropshipping to " + shipTo.code()
                        + ". Check the link, or pick another product.");
            }
            String fullNote = full ? " Auto-track is full (" + maxAutoPerClient + " of " + maxAutoPerClient
                    + " for this client), so it was added as manual — switch another product to manual to auto-track this one." : "";
            if (r.tracker().getStatus() == TrackedProduct.Status.ERROR) {
                return new Result(r.tracker(), "Added. The first price check didn't work (" + r.tracker().getLastError() + ") — "
                        + (isAuto(r.tracker()) ? "it will try again automatically." : "press Check now to try again.") + fullNote, "warn");
            }
            String title = shorten(r.tracker().getTitle());
            if (full) {
                return new Result(r.tracker(), "Added \"" + title + "\"." + fullNote, "warn");
            }
            if (!isAuto(r.tracker())) {
                return new Result(r.tracker(), "Added \"" + title + "\" as manual — press Check now whenever you want a fresh price.", "success");
            }
            return new Result(r.tracker(), "Now auto-tracking \"" + title + "\". Next check in " + interval + " hours.", "success");
        } catch (DuplicateKeyException e) {
            // The pasted id was a country id of a product already tracked under its main id.
            trackers.deleteById(t.getId());
            snapshots.deleteByTrackerId(t.getId());
            throw BusinessException.conflict("You're already tracking this product.");
        }
    }

    /**
     * Changes schedule, auto/manual, target or note. Turning auto-tracking on when the client's slots are full needs
     * {@code swapWithId}: that auto-tracked product becomes manual to make room.
     */
    public UpdateResult update(String clientId, String id, Integer intervalHours, Boolean autoTrack, String swapWithId,
                               BigDecimal targetPrice, Boolean clearTarget, String note) {
        TrackedProduct t = owned(clientId, id);
        Instant now = Instant.now();
        String message = "Saved.";
        if (intervalHours != null) {
            int interval = interval(intervalHours);
            if (interval != t.getIntervalHours()) {
                t.setIntervalHours(interval);
                if (isAuto(t)) {
                    t.setNextCheckAt(PriceTrackerMath.resumeAt(t.getLastCheckedAt(), interval, now));
                }
                message = isAuto(t) ? "Checks every " + interval + " hours from now on." : "Saved — it will check every " + interval + " hours when auto-tracked.";
            }
        }
        if (Boolean.TRUE.equals(clearTarget)) {
            t.setTargetPrice(null);
        } else if (targetPrice != null) {
            t.setTargetPrice(target(targetPrice));
        }
        if (note != null) {
            t.setNote(note(note));
        }
        TrackedProduct swapped = null;
        if (autoTrack != null && autoTrack != isAuto(t)) {
            if (!autoTrack) {
                t.setAutoTrack(false);
                t.setAutoSince(null);
                t.setNextCheckAt(null);
                message = "Switched to manual — it's checked only when you press Check now. One auto-track slot is free.";
            } else {
                if (autoCount(t.getClientId()) >= maxAutoPerClient) {
                    if (swapWithId == null || swapWithId.isBlank()) {
                        throw BusinessException.conflict("Auto-track is full: " + maxAutoPerClient + " of " + maxAutoPerClient
                                + " products of this client are checked automatically. Switch one to manual first, or swap it with this one.");
                    }
                    if (swapWithId.trim().equals(t.getId())) {
                        throw BusinessException.badRequest("Pick a different product to swap with.");
                    }
                    TrackedProduct other = owned(clientId, swapWithId.trim());
                    if (!isAuto(other)) {
                        throw BusinessException.conflict("That product isn't auto-tracked any more. Refresh the page and try again.");
                    }
                    swapped = setManual(other);
                }
                t.setAutoTrack(true);
                t.setAutoSince(now);
                t.setNextCheckAt(PriceTrackerMath.resumeAt(t.getLastCheckedAt(), t.getIntervalHours(), now));
                TrackedProduct saved = trackers.save(t);
                if (!keepsSlot(saved)) {
                    setManual(saved);
                    if (swapped != null) {
                        restoreAuto(swapped);
                    }
                    throw BusinessException.conflict("Another product took the last auto-track slot a moment ago. Refresh the page and try again.");
                }
                Duration in = Duration.between(now, saved.getNextCheckAt());
                message = "Auto-tracking on — " + (in.toMinutes() < 2 ? "it will be checked in a few minutes." : "next check in " + human(in) + ".")
                        + (swapped != null ? " \"" + shorten(swapped.getTitle()) + "\" is manual now." : "");
                return new UpdateResult(saved, swapped, message);
            }
        }
        return new UpdateResult(trackers.save(t), null, message);
    }

    private TrackedProduct setManual(TrackedProduct t) {
        mongo.updateFirst(new Query(Criteria.where("_id").is(t.getId())), manualUpdate(), TrackedProduct.class);
        t.setAutoTrack(false);
        t.setAutoSince(null);
        t.setNextCheckAt(null);
        return t;
    }

    /** Undo a swap: the product gets its auto-track slot back with its old place in the queue. */
    private void restoreAuto(TrackedProduct t) {
        Instant now = Instant.now();
        mongo.updateFirst(new Query(Criteria.where("_id").is(t.getId())), new Update().set("autoTrack", true)
                .set("autoSince", now).set("nextCheckAt", PriceTrackerMath.resumeAt(t.getLastCheckedAt(), t.getIntervalHours(), now)), TrackedProduct.class);
    }

    private static Update manualUpdate() {
        return new Update().set("autoTrack", false).set("autoSince", null).set("nextCheckAt", null);
    }

    /** False when the client has more auto-tracked products than allowed and this one turned it on last. */
    private boolean keepsSlot(TrackedProduct t) {
        List<TrackedProduct> autos = mongo.find(new Query(Criteria.where("clientId").is(t.getClientId()).and("autoTrack").is(true)), TrackedProduct.class);
        return !PriceTrackerMath.overLimit(autos, maxAutoPerClient).contains(t.getId());
    }

    static boolean isAuto(TrackedProduct t) {
        return Boolean.TRUE.equals(t.getAutoTrack());
    }

    private static String human(Duration d) {
        long m = Math.max(1, d.toMinutes());
        if (m < 60) {
            return m + " min";
        }
        long h = m / 60, rest = m % 60;
        return h + " h" + (rest > 0 && h < 10 ? " " + rest + " min" : "");
    }

    public void delete(String clientId, String id) {
        TrackedProduct t = owned(clientId, id);
        snapshots.deleteByTrackerId(t.getId());
        trackers.deleteById(t.getId());
    }

    public List<PriceSnapshot> history(String clientId, String id, int limit, Instant before) {
        TrackedProduct t = owned(clientId, id);
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limit, 200)));
        return before == null ? snapshots.findByTrackerIdOrderByFetchedAtDesc(t.getId(), page)
                : snapshots.findByTrackerIdAndFetchedAtBeforeOrderByFetchedAtDesc(t.getId(), before, page);
    }

    public Result checkNow(String clientId, String id) {
        TrackedProduct t = owned(clientId, id);
        if (t.getLastCheckedAt() != null && Duration.between(t.getLastCheckedAt(), Instant.now()).compareTo(MANUAL_MIN_GAP) < 0) {
            return new Result(t, "Checked less than 2 minutes ago — showing that reading. Try again in a moment.", "info");
        }
        if (!claim(t.getId())) {
            return new Result(t, "A check for this product is already running. Refresh in a moment.", "info");
        }
        return check(trackers.findById(t.getId()).orElse(t), PriceSnapshot.Source.MANUAL);
    }

    // ================================================================ checking

    /** Claims the next due product for a scheduler run (atomic, so parallel servers never take the same one). */
    public Optional<TrackedProduct> claimNextDue() {
        Instant now = Instant.now();
        Query q = new Query(Criteria.where("autoTrack").is(true).and("nextCheckAt").lte(now)
                .orOperator(Criteria.where("leaseUntil").exists(false), Criteria.where("leaseUntil").is(null), Criteria.where("leaseUntil").lt(now)))
                .with(Sort.by(Sort.Direction.ASC, "nextCheckAt")).limit(1);
        return Optional.ofNullable(mongo.findAndModify(q, new Update().set("leaseUntil", now.plus(LEASE)),
                FindAndModifyOptions.options().returnNew(true), TrackedProduct.class));
    }

    private boolean claim(String id) {
        Instant now = Instant.now();
        Query q = new Query(Criteria.where("_id").is(id)
                .orOperator(Criteria.where("leaseUntil").exists(false), Criteria.where("leaseUntil").is(null), Criteria.where("leaseUntil").lt(now)));
        return mongo.findAndModify(q, new Update().set("leaseUntil", now.plus(LEASE)), TrackedProduct.class) != null;
    }

    /** Asks AliExpress for the latest reading and records it. Never throws for AliExpress problems. */
    public Result check(TrackedProduct t, PriceSnapshot.Source source) {
        Instant now = Instant.now();
        SupplierProductView v = null;
        BusinessException rejected = null;
        String failure = null;
        try {
            v = supplier.lookup(t.getProductId(), t.getCountry(), t.getCurrency(), true);
        } catch (BusinessException e) {
            rejected = e;
        } catch (Exception e) {
            LOG.warn("Price check of {} failed", t.getProductId(), e);
            failure = "Something went wrong while checking AliExpress.";
        }
        // AliExpress can take a while: keep what the user changed meanwhile (auto/manual, schedule, target, note),
        // and never bring back a product they removed.
        if (!mergeFresh(t)) {
            return new Result(t, "This product was removed while it was being checked.", "info");
        }
        t.setLastCheckedAt(now);
        t.setLeaseUntil(null);
        if (rejected != null) {
            return rejected.getCode() == 404 ? recordUnavailable(t, rejected.getMessage(), source) : recordFailure(t, rejected.getMessage());
        }
        if (failure != null) {
            return recordFailure(t, failure);
        }
        if (v.isStale()) {
            String why = v.getWarnings().isEmpty() ? "AliExpress couldn't be reached." : v.getWarnings().get(0);
            return recordFailure(t, why);
        }
        if (!v.isAvailable() && v.getPriceMin() == null) {
            return recordUnavailable(t, v.getUnavailableReason() != null ? v.getUnavailableReason() : "Not available on AliExpress right now.", source);
        }
        return recordReading(t, PriceTrackerMath.reading(v), v, source);
    }

    private Result recordReading(TrackedProduct t, PriceReading reading, SupplierProductView v, PriceSnapshot.Source source) {
        PriceReading prev = t.getLatest();
        boolean same = prev != null && prev.getFetchedAt() != null && prev.getFetchedAt().equals(reading.getFetchedAt());
        if (v != null) {
            if (v.getTitle() != null) {
                t.setTitle(v.getTitle());
            }
            if (v.getImage() != null) {
                t.setImage(v.getImage());
            }
            if (v.getProductId() != null && !v.getProductId().equals(t.getProductId())) {
                t.setProductId(v.getProductId());
                t.setProductUrl("https://www.aliexpress.com/item/" + v.getProductId() + ".html");
            }
            LinkedHashSet<String> aliases = new LinkedHashSet<>(t.getIdAliases());
            aliases.add(t.getProductId());
            if (v.getCountryProductId() != null) {
                aliases.add(v.getCountryProductId());
            }
            t.setIdAliases(new ArrayList<>(aliases));
        }
        t.setStatus(reading.isAvailable() ? TrackedProduct.Status.OK : TrackedProduct.Status.UNAVAILABLE);
        t.setLastError(null);
        t.setConsecutiveFailures(0);
        t.setLastSuccessAt(Instant.now());
        scheduleIn(t, Duration.ofHours(t.getIntervalHours()));
        if (same) {
            // AliExpress gave the reading we already have (checked again within minutes): nothing new to store.
            return new Result(trackers.save(t), "No change since the last check.", "info");
        }
        PriceChanges changes = PriceTrackerMath.compare(prev, reading);
        t.setLatest(reading);
        t.setLatestChanges(changes);
        t.setCheckCount(t.getCheckCount() + 1);
        BigDecimal price = reading.getPriceMin();
        if (price != null) {
            if (t.getFirstPrice() == null) {
                t.setFirstPrice(price);
            }
            if (t.getLowestPrice() == null || price.compareTo(t.getLowestPrice()) < 0) {
                t.setLowestPrice(price);
                t.setLowestPriceAt(reading.getFetchedAt());
            }
            if (t.getHighestPrice() == null || price.compareTo(t.getHighestPrice()) > 0) {
                t.setHighestPrice(price);
                t.setHighestPriceAt(reading.getFetchedAt());
            }
        }
        TrackedProduct saved = trackers.save(t);

        PriceSnapshot s = new PriceSnapshot();
        s.setTrackerId(saved.getId());
        s.setClientId(saved.getClientId());
        s.setFetchedAt(reading.getFetchedAt());
        s.setSource(source);
        s.setReading(reading);
        s.setChanges(changes);
        snapshots.save(s);
        trimHistory(saved.getId());
        return new Result(saved, summary(changes, reading, saved.getCurrency()), "success");
    }

    private Result recordUnavailable(TrackedProduct t, String reason, PriceSnapshot.Source source) {
        PriceReading r = PriceTrackerMath.unavailable(reason, t.getCurrency());
        if (t.getLatest() != null && !t.getLatest().isAvailable() && t.getLatest().getPriceMin() == null) {
            // Still unavailable: no need for another identical history row.
            t.setStatus(TrackedProduct.Status.UNAVAILABLE);
            t.setLastError(null);
            t.setConsecutiveFailures(0);
            scheduleIn(t, Duration.ofHours(t.getIntervalHours()));
            return new Result(trackers.save(t), "Still not available on AliExpress.", "warn");
        }
        Result res = recordReading(t, r, null, source);
        return new Result(res.tracker(), "Not available on AliExpress any more: " + reason, "warn");
    }

    private Result recordFailure(TrackedProduct t, String message) {
        t.setConsecutiveFailures(t.getConsecutiveFailures() + 1);
        t.setLastError(message);
        // Keep showing the last good reading; only mark as an error when there's nothing to show or it keeps failing.
        if (t.getLatest() == null || t.getConsecutiveFailures() >= 3) {
            t.setStatus(TrackedProduct.Status.ERROR);
        }
        scheduleIn(t, PriceTrackerMath.retryAfter(t.getConsecutiveFailures(), t.getIntervalHours()));
        return new Result(trackers.save(t), "Couldn't check the price: " + message
                + (isAuto(t) ? "" : " Press Check now to try again."), "error");
    }

    /** Auto-tracked: next check after {@code d}. Manual: no automatic check. */
    private static void scheduleIn(TrackedProduct t, Duration d) {
        t.setNextCheckAt(isAuto(t) ? Instant.now().plus(d) : null);
    }

    /** Copies the fields the user may have changed during a check; false if the product was removed. */
    private boolean mergeFresh(TrackedProduct t) {
        if (t.getId() == null) {
            return true;
        }
        Optional<TrackedProduct> fresh = trackers.findById(t.getId());
        if (fresh.isEmpty()) {
            return false;
        }
        TrackedProduct f = fresh.get();
        t.setAutoTrack(f.getAutoTrack());
        t.setAutoSince(f.getAutoSince());
        t.setIntervalHours(f.getIntervalHours());
        t.setTargetPrice(f.getTargetPrice());
        t.setNote(f.getNote());
        return true;
    }

    private void trimHistory(String trackerId) {
        long n = snapshots.countByTrackerId(trackerId);
        if (n <= maxHistory) {
            return;
        }
        List<PriceSnapshot> old = mongo.find(new Query(Criteria.where("trackerId").is(trackerId))
                .with(Sort.by(Sort.Direction.ASC, "fetchedAt")).limit((int) (n - maxHistory)), PriceSnapshot.class);
        snapshots.deleteAll(old);
    }

    // ================================================================ helpers

    static String summary(PriceChanges c, PriceReading r, String currency) {
        if (!r.isAvailable()) {
            return "Checked: not available on AliExpress right now.";
        }
        if (c.isFirst()) {
            return "First reading saved.";
        }
        List<String> parts = new ArrayList<>();
        if (c.getPriceDelta() != null && c.getPriceDelta().signum() != 0) {
            parts.add("price " + (c.getPriceDelta().signum() < 0 ? "down " : "up ") + c.getPriceDelta().abs().setScale(2, RoundingMode.HALF_UP) + " " + currency);
        }
        if (c.getSalesDelta() != null && c.getSalesDelta() > 0) {
            parts.add(c.getSalesDelta() + " more sold");
        }
        if (c.getAvailability() != null) {
            parts.add(switch (c.getAvailability()) {
                case "WENT_OUT_OF_STOCK" -> "now out of stock";
                case "BACK_IN_STOCK" -> "back in stock";
                case "BACK_AVAILABLE" -> "available again";
                default -> "no longer available";
            });
        }
        return parts.isEmpty() ? "Checked: no change in price." : "Checked: " + String.join(", ", parts) + ".";
    }

    private Optional<TrackedProduct> findDuplicate(String clientId, String country, String currency, String id) {
        return trackers.findFirstByClientIdAndCountryAndCurrencyAndIdAliasesContaining(clientId, country, currency, id);
    }

    private Client requireClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        return clients.findById(clientId.trim()).orElseThrow(() -> BusinessException.notFound("This client doesn't exist any more. Pick another client."));
    }

    private TrackedProduct owned(String clientId, String id) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        return trackers.findById(id).filter(t -> t.getClientId().equals(clientId.trim()))
                .orElseThrow(() -> BusinessException.notFound("This tracked product doesn't exist any more. Refresh the page."));
    }

    static int interval(Integer hours) {
        int h = hours == null ? 24 : hours;
        if (!PriceTrackerMath.INTERVALS.contains(h)) {
            throw BusinessException.badRequest("Check every 6, 12 or 24 hours.");
        }
        return h;
    }

    static BigDecimal target(BigDecimal v) {
        if (v == null) {
            return null;
        }
        if (v.signum() <= 0 || v.compareTo(MAX_TARGET) > 0) {
            throw BusinessException.badRequest("Enter a target price above 0 (or leave it empty).");
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    static String note(String v) {
        if (v == null) {
            return null;
        }
        String s = v.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (s.length() > MAX_NOTE) {
            throw BusinessException.badRequest("Keep the note under " + MAX_NOTE + " characters.");
        }
        return s.isEmpty() ? null : s;
    }

    private static String shorten(String s) {
        if (s == null) {
            return "product";
        }
        return s.length() > 60 ? s.substring(0, 57) + "…" : s;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }
}
