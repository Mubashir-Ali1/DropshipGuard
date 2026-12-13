package org.example.Service.pricetracker;

import org.example.bean.response.SupplierProductView;
import org.example.common.BusinessException;
import org.example.entity.PriceChanges;
import org.example.entity.PriceReading;
import org.example.entity.TrackedProduct;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PriceTrackerMathTest {

    private static PriceReading reading(String price, int stock, Integer sold, Double rating, Integer reviews) {
        PriceReading r = new PriceReading();
        r.setAvailable(true);
        r.setCurrency("USD");
        r.setPriceMin(price == null ? null : new BigDecimal(price));
        r.setTotalStock(stock);
        r.setSalesCount(sold);
        r.setRating(rating);
        r.setReviewCount(reviews);
        PriceReading.Variant v = new PriceReading.Variant();
        v.setSkuId("1");
        v.setPrice(r.getPriceMin());
        v.setStock(stock);
        r.getVariants().add(v);
        return r;
    }

    @Test
    void firstReadingHasNoDeltas() {
        PriceChanges c = PriceTrackerMath.compare(null, reading("5.00", 10, 3, 4.5, 2));
        assertTrue(c.isFirst());
        assertNull(c.getPriceDelta());
    }

    @Test
    void priceDropSalesAndRatingDeltas() {
        PriceChanges c = PriceTrackerMath.compare(reading("10.00", 100, 50, 4.5, 20), reading("8.50", 90, 58, 4.6, 23));
        assertEquals(new BigDecimal("-1.50"), c.getPriceDelta());
        assertEquals(-15.0, c.getPricePct());
        assertEquals(8, c.getSalesDelta());
        assertEquals(-10, c.getStockDelta());
        assertEquals(0.1, c.getRatingDelta(), 1e-9);
        assertEquals(3, c.getReviewDelta());
        assertEquals(1, c.getVariantsRepriced());
        assertNull(c.getAvailability());
    }

    @Test
    void stockAndAvailabilityTransitions() {
        assertEquals("WENT_OUT_OF_STOCK", PriceTrackerMath.compare(reading("5", 10, null, null, null), reading("5", 0, null, null, null)).getAvailability());
        assertEquals("BACK_IN_STOCK", PriceTrackerMath.compare(reading("5", 0, null, null, null), reading("5", 4, null, null, null)).getAvailability());
        PriceReading gone = PriceTrackerMath.unavailable("Offline", "USD");
        PriceChanges c = PriceTrackerMath.compare(reading("5", 10, null, null, null), gone);
        assertEquals("WENT_UNAVAILABLE", c.getAvailability());
        assertNull(c.getPriceDelta(), "no price to compare when it's gone");
        assertNull(c.getStockDelta());
        assertEquals("BACK_AVAILABLE", PriceTrackerMath.compare(gone, reading("5", 10, null, null, null)).getAvailability());
    }

    @Test
    void differentCurrencyIsNotCompared() {
        PriceReading gbp = reading("4.00", 1, null, null, null);
        gbp.setCurrency("GBP");
        assertNull(PriceTrackerMath.compare(reading("5.00", 1, null, null, null), gbp).getPriceDelta());
    }

    @Test
    void zeroPreviousPriceHasNoPercent() {
        PriceChanges c = PriceTrackerMath.compare(reading("0", 1, null, null, null), reading("2", 1, null, null, null));
        assertEquals(new BigDecimal("2.00"), c.getPriceDelta());
        assertNull(c.getPricePct());
    }

    @Test
    void retryBacksOffUpToTheInterval() {
        assertEquals(Duration.ofMinutes(15), PriceTrackerMath.retryAfter(1, 12));
        assertEquals(Duration.ofMinutes(30), PriceTrackerMath.retryAfter(2, 12));
        assertEquals(Duration.ofMinutes(60), PriceTrackerMath.retryAfter(3, 12));
        assertEquals(Duration.ofHours(6), PriceTrackerMath.retryAfter(20, 6));
    }

    @Test
    void readingKeepsAtMost60Variants() {
        SupplierProductView v = new SupplierProductView();
        v.setAvailable(true);
        for (int i = 0; i < 100; i++) {
            SupplierProductView.Variant x = new SupplierProductView.Variant();
            x.setSkuId(String.valueOf(i));
            v.getVariants().add(x);
        }
        assertEquals(60, PriceTrackerMath.reading(v).getVariants().size());
    }

    @Test
    void inputsAreValidated() {
        assertEquals(24, PriceTrackerService.interval(null));
        assertEquals(12, PriceTrackerService.interval(12));
        assertThrows(BusinessException.class, () -> PriceTrackerService.interval(1));
        assertNull(PriceTrackerService.target(null));
        assertEquals(new BigDecimal("4.57"), PriceTrackerService.target(new BigDecimal("4.567")));
        assertThrows(BusinessException.class, () -> PriceTrackerService.target(BigDecimal.ZERO));
        assertNull(PriceTrackerService.note("   "));
        assertEquals("a b", PriceTrackerService.note(" a \n b "));
        assertThrows(BusinessException.class, () -> PriceTrackerService.note("x".repeat(201)));
    }

    @Test
    void summaryReadsNaturally() {
        PriceChanges c = PriceTrackerMath.compare(reading("10.00", 5, 10, null, null), reading("9.00", 0, 12, null, null));
        String s = PriceTrackerService.summary(c, reading("9.00", 0, 12, null, null), "USD");
        assertTrue(s.contains("price down 1.00 USD"), s);
        assertTrue(s.contains("2 more sold"), s);
        assertTrue(s.contains("out of stock"), s);
    }
    private static TrackedProduct auto(String id, String client, Instant since) {
        TrackedProduct t = new TrackedProduct();
        t.setId(id);
        t.setClientId(client);
        t.setAutoTrack(true);
        t.setAutoSince(since);
        t.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        return t;
    }

    @Test
    void resumeAtWaitsForTheIntervalButNeverSchedulesInThePast() {
        Instant now = Instant.parse("2026-12-07T12:00:00Z");
        assertEquals(now, PriceTrackerMath.resumeAt(null, 24, now));
        assertEquals(now, PriceTrackerMath.resumeAt(now.minus(Duration.ofHours(30)), 24, now));
        assertEquals(now.plus(Duration.ofHours(10)), PriceTrackerMath.resumeAt(now.minus(Duration.ofHours(2)), 12, now));
    }

    @Test
    void overLimitKeepsWhoeverTurnedAutoOnFirstPerClient() {
        Instant t0 = Instant.parse("2026-12-01T00:00:00Z");
        List<TrackedProduct> autos = List.of(
                auto("c", "A", t0.plusSeconds(30)), auto("a", "A", t0), auto("b", "A", t0.plusSeconds(10)),
                auto("x", "B", t0.plusSeconds(99)), auto("y", "B", t0));
        assertEquals(List.of("c"), PriceTrackerMath.overLimit(autos, 2));
        assertEquals(List.of(), PriceTrackerMath.overLimit(autos, 3));
        assertEquals(List.of("b", "c", "x"), PriceTrackerMath.overLimit(autos, 1));
        assertEquals(5, PriceTrackerMath.overLimit(autos, 0).size());
    }

    @Test
    void overLimitBreaksTiesBySinceThenCreatedThenId() {
        Instant same = Instant.parse("2026-12-01T00:00:00Z");
        TrackedProduct noSince = auto("old", "A", null); // legacy: falls back to createdAt (2026-01-01), so it is first
        assertEquals(List.of("z"), PriceTrackerMath.overLimit(List.of(auto("z", "A", same), auto("m", "A", same), noSince), 2));
    }
}
