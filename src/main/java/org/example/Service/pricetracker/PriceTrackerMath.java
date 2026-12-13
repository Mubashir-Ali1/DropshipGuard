package org.example.Service.pricetracker;

import org.example.bean.response.SupplierProductView;
import org.example.entity.PriceChanges;
import org.example.entity.PriceReading;
import org.example.entity.TrackedProduct;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Pure helpers for the Price tracker: building a reading, comparing two readings, retry timing. Unit-tested. */
public final class PriceTrackerMath {

    /** Check intervals a user can pick. */
    public static final Set<Integer> INTERVALS = Set.of(6, 12, 24);
    /** At most this many variants are kept per reading (a few products have hundreds). */
    static final int MAX_VARIANTS = 60;

    private PriceTrackerMath() {
    }

    public static PriceReading reading(SupplierProductView v) {
        PriceReading r = new PriceReading();
        r.setFetchedAt(v.getFetchedAt() != null ? v.getFetchedAt() : Instant.now());
        r.setAvailable(v.isAvailable());
        r.setUnavailableReason(v.getUnavailableReason());
        r.setStatus(v.getStatus());
        r.setCurrency(v.getCurrency());
        r.setPriceMin(v.getPriceMin());
        r.setPriceMax(v.getPriceMax());
        r.setRegularPriceMin(v.getRegularPriceMin());
        r.setRegularPriceMax(v.getRegularPriceMax());
        r.setTotalStock(v.getTotalStock());
        r.setVariantCount(v.getVariantCount());
        r.setInStockVariants(v.getInStockVariants());
        r.setSalesCount(v.getSalesCount());
        r.setRating(v.getRating());
        r.setReviewCount(v.getReviewCount());
        r.setDeliveryDays(v.getDeliveryDays());
        r.setStoreName(v.getStoreName());
        r.setStoreRating(v.getStoreRating());
        r.setStoreShippingRating(v.getStoreShippingRating());
        r.setStoreCommunicationRating(v.getStoreCommunicationRating());
        if (v.getVariants() != null) {
            v.getVariants().stream().limit(MAX_VARIANTS).forEach(x -> {
                PriceReading.Variant pv = new PriceReading.Variant();
                pv.setSkuId(x.getSkuId());
                pv.setName(x.getName());
                pv.setPrice(x.getPrice());
                pv.setStock(x.getStock());
                r.getVariants().add(pv);
            });
        }
        return r;
    }

    /** A reading for a product AliExpress no longer sells to that country (nothing else is known). */
    public static PriceReading unavailable(String reason, String currency) {
        PriceReading r = new PriceReading();
        r.setFetchedAt(Instant.now());
        r.setAvailable(false);
        r.setUnavailableReason(reason);
        r.setCurrency(currency);
        return r;
    }

    public static PriceChanges compare(PriceReading prev, PriceReading cur) {
        PriceChanges c = new PriceChanges();
        if (prev == null) {
            c.setFirst(true);
            return c;
        }
        if (cur.getPriceMin() != null && prev.getPriceMin() != null && sameCurrency(prev, cur)) {
            BigDecimal d = cur.getPriceMin().subtract(prev.getPriceMin());
            c.setPriceDelta(d.setScale(2, RoundingMode.HALF_UP));
            if (prev.getPriceMin().signum() > 0) {
                c.setPricePct(d.multiply(BigDecimal.valueOf(100)).divide(prev.getPriceMin(), 2, RoundingMode.HALF_UP).doubleValue());
            }
        }
        c.setSalesDelta(diff(prev.getSalesCount(), cur.getSalesCount()));
        c.setReviewDelta(diff(prev.getReviewCount(), cur.getReviewCount()));
        c.setDeliveryDelta(diff(prev.getDeliveryDays(), cur.getDeliveryDays()));
        if (prev.isAvailable() && cur.isAvailable()) {
            c.setStockDelta(cur.getTotalStock() - prev.getTotalStock());
        }
        if (prev.getRating() != null && cur.getRating() != null) {
            c.setRatingDelta(Math.round((cur.getRating() - prev.getRating()) * 100) / 100.0);
        }
        Map<String, BigDecimal> before = new HashMap<>();
        prev.getVariants().forEach(v -> before.put(v.getSkuId(), v.getPrice()));
        int repriced = 0;
        for (PriceReading.Variant v : cur.getVariants()) {
            BigDecimal p = before.get(v.getSkuId());
            if (p != null && v.getPrice() != null && p.compareTo(v.getPrice()) != 0) {
                repriced++;
            }
        }
        c.setVariantsRepriced(repriced);

        boolean prevStock = prev.isAvailable() && prev.getTotalStock() > 0;
        boolean curStock = cur.isAvailable() && cur.getTotalStock() > 0;
        if (prev.isAvailable() && !cur.isAvailable()) {
            c.setAvailability("WENT_UNAVAILABLE");
        } else if (!prev.isAvailable() && cur.isAvailable()) {
            c.setAvailability("BACK_AVAILABLE");
        } else if (prevStock && !curStock) {
            c.setAvailability("WENT_OUT_OF_STOCK");
        } else if (!prevStock && curStock) {
            c.setAvailability("BACK_IN_STOCK");
        }
        return c;
    }

    /** After a failed check: retry sooner than the normal interval (15 min, 30, 60, … capped at the interval). */
    public static Duration retryAfter(int consecutiveFailures, int intervalHours) {
        long minutes = 15L << Math.min(6, Math.max(0, consecutiveFailures - 1));
        return Duration.ofMinutes(Math.min(minutes, intervalHours * 60L));
    }

    /** When an auto-tracked product is next due after auto-tracking is turned (back) on: one interval after its last check, or now. */
    public static Instant resumeAt(Instant lastCheckedAt, int intervalHours, Instant now) {
        if (lastCheckedAt == null) {
            return now;
        }
        Instant due = lastCheckedAt.plus(Duration.ofHours(intervalHours));
        return due.isBefore(now) ? now : due;
    }

    /** Order of auto-track slots: whoever turned auto-tracking on first keeps it (then oldest product, then id). */
    public static final Comparator<TrackedProduct> SLOT_ORDER = Comparator
            .comparing((TrackedProduct t) -> slotTime(t))
            .thenComparing(t -> t.getCreatedAt() == null ? Instant.EPOCH : t.getCreatedAt())
            .thenComparing(t -> t.getId() == null ? "" : t.getId());

    /**
     * Ids of auto-tracked products beyond {@code max} per client, i.e. the ones that must become manual
     * (e.g. after two adds raced, or the limit was lowered). Products of the same client keep {@link #SLOT_ORDER}.
     */
    public static List<String> overLimit(List<TrackedProduct> autos, int max) {
        List<TrackedProduct> sorted = new ArrayList<>(autos);
        sorted.sort(Comparator.comparing((TrackedProduct t) -> Objects.toString(t.getClientId(), "")).thenComparing(SLOT_ORDER));
        Map<String, Integer> used = new HashMap<>();
        List<String> out = new ArrayList<>();
        for (TrackedProduct t : sorted) {
            int n = used.merge(Objects.toString(t.getClientId(), ""), 1, Integer::sum);
            if (n > Math.max(0, max)) {
                out.add(t.getId());
            }
        }
        return out;
    }

    private static Instant slotTime(TrackedProduct t) {
        if (t.getAutoSince() != null) {
            return t.getAutoSince();
        }
        return t.getCreatedAt() == null ? Instant.EPOCH : t.getCreatedAt();
    }

    private static boolean sameCurrency(PriceReading a, PriceReading b) {
        return a.getCurrency() == null || b.getCurrency() == null || a.getCurrency().equalsIgnoreCase(b.getCurrency());
    }

    private static Integer diff(Integer a, Integer b) {
        return a == null || b == null ? null : b - a;
    }
}
