package org.example.Service.dashboard;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DashboardMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void abcSplitsByShareOfProfit() {
        Map<String, BigDecimal> p = new LinkedHashMap<>();
        p.put("fish", d("700"));   // starts at 0%   -> A
        p.put("lion", d("150"));   // starts at 70%  -> A (crosses 80%)
        p.put("cat", d("100"));    // starts at 85%  -> B
        p.put("dog", d("50"));     // starts at 95%  -> C
        p.put("loss", d("-20"));   // not profitable -> C
        p.put("none", null);       // no profit      -> C
        Map<String, DashboardMath.Abc> abc = DashboardMath.abc(p);
        assertEquals(DashboardMath.Abc.A, abc.get("fish"));
        assertEquals(DashboardMath.Abc.A, abc.get("lion"));
        assertEquals(DashboardMath.Abc.B, abc.get("cat"));
        assertEquals(DashboardMath.Abc.C, abc.get("dog"));
        assertEquals(DashboardMath.Abc.C, abc.get("loss"));
        assertEquals(DashboardMath.Abc.C, abc.get("none"));
    }

    @Test
    void abcWithOnlyOneProfitableItemMakesItA() {
        Map<String, DashboardMath.Abc> abc = DashboardMath.abc(Map.of("only", d("5"), "loss", d("-1")));
        assertEquals(DashboardMath.Abc.A, abc.get("only"));
        assertEquals(DashboardMath.Abc.C, abc.get("loss"));
    }

    @Test
    void abcWithNoProfitIsAllC() {
        Map<String, DashboardMath.Abc> abc = DashboardMath.abc(Map.of("a", d("-3"), "b", d("0")));
        assertEquals(DashboardMath.Abc.C, abc.get("a"));
        assertEquals(DashboardMath.Abc.C, abc.get("b"));
    }

    @Test
    void ageBands() {
        assertEquals(0, DashboardMath.bandIndex(0));
        assertEquals(0, DashboardMath.bandIndex(30));
        assertEquals(1, DashboardMath.bandIndex(31));
        assertEquals(2, DashboardMath.bandIndex(90));
        assertEquals(3, DashboardMath.bandIndex(91));
        assertEquals(4, DashboardMath.bandIndex(181));
        assertEquals(4, DashboardMath.bandIndex(5000));
        assertEquals(0, DashboardMath.bandIndex(-3)); // clock skew / future date
    }

    @Test
    void chartBucketsCoverThePeriodExactly() {
        LocalDate from = LocalDate.of(2026, 10, 25);
        LocalDate to = LocalDate.of(2026, 11, 8);
        assertEquals(DashboardMath.Granularity.DAY, DashboardMath.granularity(15));
        assertEquals(15, DashboardMath.buckets(from, to, DashboardMath.Granularity.DAY).size());

        List<DashboardMath.Bucket> weeks = DashboardMath.buckets(LocalDate.of(2026, 9, 1), to, DashboardMath.Granularity.WEEK);
        assertEquals(LocalDate.of(2026, 9, 1), weeks.get(0).start());
        assertEquals(to, weeks.get(weeks.size() - 1).end()); // last week is cut at the end date

        List<DashboardMath.Bucket> months = DashboardMath.buckets(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 3, 10), DashboardMath.Granularity.MONTH);
        assertEquals(3, months.size());
        assertEquals(LocalDate.of(2026, 1, 31), months.get(0).end());
        assertEquals(LocalDate.of(2026, 3, 10), months.get(2).end());
        assertEquals(DashboardMath.Granularity.MONTH, DashboardMath.granularity(200));
    }

    @Test
    void ratios() {
        // 300 cost of goods in 30 days, 600 average stock -> 0.5 per month -> about 6.1 a year, ~60 days of inventory
        assertEquals(d("6.1"), DashboardMath.annualTurnover(d("300"), d("600"), 30));
        assertEquals(60, DashboardMath.daysOfInventory(d("300"), d("600"), 30));
        assertEquals(d("1.50"), DashboardMath.gmroi(d("900"), d("600")));
        assertEquals(75, DashboardMath.sellThrough(30, 10));
        assertEquals(d("25.0"), DashboardMath.changePct(d("125"), d("100")));
        assertEquals(d("50.0"), DashboardMath.changePct(d("-50"), d("-100"))); // a loss shrinking is an improvement
    }

    @Test
    void medianHandlesOddEvenEmptyAndNulls() {
        assertEquals(d("2"), DashboardMath.median(List.of(d("3"), d("1"), d("2"))));
        assertEquals(d("2.5000"), DashboardMath.median(List.of(d("1"), d("4"), d("2"), d("3"))));
        assertNull(DashboardMath.median(List.of()));
        assertEquals(d("5"), DashboardMath.median(java.util.Arrays.asList(null, d("5"), null)));
    }

    @Test
    void quadrants() {
        BigDecimal pace = d("1.0"), margin = d("30");
        assertEquals(DashboardMath.Quadrant.STAR, DashboardMath.quadrant(d("2"), d("40"), pace, margin));
        assertEquals(DashboardMath.Quadrant.VOLUME, DashboardMath.quadrant(d("2"), d("10"), pace, margin));
        assertEquals(DashboardMath.Quadrant.NICHE, DashboardMath.quadrant(d("0.5"), d("40"), pace, margin));
        assertEquals(DashboardMath.Quadrant.PROBLEM, DashboardMath.quadrant(d("0.5"), d("10"), pace, margin));
        assertEquals(DashboardMath.Quadrant.STAR, DashboardMath.quadrant(pace, margin, pace, margin)); // on the line counts as high
        assertEquals(DashboardMath.Quadrant.VOLUME, DashboardMath.quadrant(d("2"), null, pace, margin)); // no margin = low
    }

    @Test
    void costDirection() {
        assertEquals("UP", DashboardMath.costDirection(d("5.00"), d("5.25")));    // +5%
        assertEquals("FLAT", DashboardMath.costDirection(d("5.00"), d("5.20")));  // +4%
        assertEquals("DOWN", DashboardMath.costDirection(d("5.00"), d("4.50")));  // -10%
        assertEquals("FLAT", DashboardMath.costDirection(BigDecimal.ZERO, d("3"))); // free first batch: no % possible
    }

    @Test
    void supplierFlags() {
        assertEquals(List.of("Reliable"), DashboardMath.supplierFlags(100, d("0"), d("0"), 0, 3));
        assertEquals(List.of(), DashboardMath.supplierFlags(100, d("0"), d("0"), 0, 1)); // too little history
        assertEquals(List.of("2 late now", "Often late", "High damage", "Units go missing"),
                DashboardMath.supplierFlags(50, d("8"), d("4"), 2, 5));
        assertEquals(d("12.5"), DashboardMath.pct(1, 8));
        assertNull(DashboardMath.pct(1, 0));
    }

    private static DashboardMath.HealthInput healthy() {
        return new DashboardMath.HealthInput(5, d("1000"), d("300"), d("30"), d("280"), 0, 0, 0, d("500"), BigDecimal.ZERO, 0);
    }

    @Test
    void healthyClientScores100() {
        DashboardMath.Health h = DashboardMath.health(healthy());
        assertEquals(100, h.score());
        assertEquals("HEALTHY", h.grade());
        assertEquals(List.of("Selling well with no problems found"), h.reasons());
    }

    @Test
    void problemsTakePointsOffWithReasonsBiggestFirst() {
        // 2 about to run out (-20), 5 waiting (-10), 1 late (-5), 50% slow stock (-20), profit 300 -> 100 (-67%: -10)
        DashboardMath.Health h = DashboardMath.health(new DashboardMath.HealthInput(
                5, d("1000"), d("100"), d("30"), d("300"), 2, 5, 1, d("500"), d("250"), 0));
        assertEquals(35, h.score());
        assertEquals("AT_RISK", h.grade());
        assertEquals("2 item(s) about to run out", h.reasons().get(0));
        assertEquals(4, h.reasons().size()); // at most four reasons
    }

    @Test
    void noSalesWithStockAndLosses() {
        DashboardMath.Health noSales = DashboardMath.health(new DashboardMath.HealthInput(
                3, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, 0, 0, 0, d("200"), BigDecimal.ZERO, 0));
        assertEquals(85, noSales.score());
        assertEquals(List.of("No sales in this period"), noSales.reasons());

        DashboardMath.Health losing = DashboardMath.health(new DashboardMath.HealthInput(
                3, d("100"), d("-20"), d("-20"), d("10"), 0, 0, 0, d("200"), BigDecimal.ZERO, 2));
        assertEquals(70, losing.score()); // losing money (-20), profit down (-10); loss orders not counted twice
        assertEquals("ATTENTION", losing.grade());
    }

    @Test
    void notStartedHasNoScore() {
        DashboardMath.Health h = DashboardMath.health(new DashboardMath.HealthInput(
                0, BigDecimal.ZERO, BigDecimal.ZERO, null, BigDecimal.ZERO, 0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0));
        assertNull(h.score());
        assertEquals("NOT_STARTED", h.grade());
    }

    @Test
    void scoreNeverGoesBelowZero() {
        DashboardMath.Health h = DashboardMath.health(new DashboardMath.HealthInput(
                9, d("100"), d("-50"), d("-50"), d("100"), 9, 50, 9, d("100"), d("100"), 9));
        assertEquals(0, h.score());
    }

    @Test
    void ratiosWithoutDataAreNullNotErrors() {
        assertNull(DashboardMath.annualTurnover(d("300"), BigDecimal.ZERO, 30));
        assertNull(DashboardMath.daysOfInventory(BigDecimal.ZERO, d("600"), 30));
        assertNull(DashboardMath.gmroi(d("10"), null));
        assertNull(DashboardMath.sellThrough(0, 0));
        assertNull(DashboardMath.changePct(d("5"), BigDecimal.ZERO));
        assertEquals(9999, DashboardMath.daysOfInventory(d("0.01"), d("1000000"), 30)); // capped
    }
}
