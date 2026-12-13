package org.example.Service.reorder;

import org.example.enums.ReorderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReorderCalculatorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 8);

    /** 90 units in 30 days (3/day) over 20 orders, 18-day delivery, 7 safety days, 30 days to cover. */
    private static ReorderCalculator.Result calc(int stock, int incoming, int backordered) {
        return ReorderCalculator.calculate(new ReorderCalculator.Input(
                stock, incoming, backordered, 90, 21, 20, 30, 30, 18, 7, 30, false, TODAY));
    }

    @Test
    void runsOutBeforeDeliveryMeansOrderNow() {
        ReorderCalculator.Result r = calc(47, 0, 0);
        assertEquals(ReorderStatus.ORDER_NOW, r.status());
        assertEquals(new BigDecimal("3.00"), r.dailyRate());
        assertEquals(15, r.daysCovered());
        assertEquals(75, r.reorderPoint());
        assertEquals(165, r.targetStock());
        assertEquals(120, r.suggestedQty()); // 165 - 47 = 118, rounded up to 120
        assertEquals(-3, r.daysUntilOrderBy());
        assertEquals(TODAY.minusDays(3), r.orderByDate());
        assertEquals(TODAY.plusDays(15), r.runOutDate());
    }

    @Test
    void belowReorderPointButStillAheadOfDeliveryMeansOrderSoon() {
        ReorderCalculator.Result r = calc(70, 0, 0);
        assertEquals(ReorderStatus.ORDER_SOON, r.status());
        assertEquals(95, r.suggestedQty());
        assertEquals(5, r.daysUntilOrderBy()); // 23 days covered - 18 delivery
    }

    @Test
    void enoughStockIsOkWithNothingToBuy() {
        ReorderCalculator.Result r = calc(120, 0, 0);
        assertEquals(ReorderStatus.OK, r.status());
        assertEquals(0, r.suggestedQty());
    }

    @Test
    void farTooMuchStockIsOverstocked() {
        assertEquals(ReorderStatus.OVERSTOCKED, calc(400, 0, 0).status());
    }

    @Test
    void stockAlreadyOnTheWayIsCounted() {
        ReorderCalculator.Result r = calc(10, 150, 0);
        assertEquals(ReorderStatus.OK, r.status());
        assertEquals(160, r.position());
        assertEquals(3, r.daysOfStockLeft()); // on the shelf only
    }

    @Test
    void waitingOrdersAreAddedToTheSuggestion() {
        ReorderCalculator.Result r = calc(0, 0, 5);
        assertEquals(ReorderStatus.ORDER_NOW, r.status());
        assertEquals(-5, r.position());
        assertEquals(0, r.daysCovered());
        assertEquals(170, r.suggestedQty()); // 165 target + 5 waiting
        assertTrue(r.reason().contains("5 unit(s) sold and waiting"));
    }

    @Test
    void noSalesIsNoSalesWithNothingToBuy() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                10, 0, 0, 0, 0, 0, 30, 30, 14, 7, 30, false, TODAY));
        assertEquals(ReorderStatus.NO_SALES, r.status());
        assertEquals(0, r.suggestedQty());
        assertNull(r.orderByDate());
    }

    @Test
    void oldWaitingOrdersWithoutRecentSalesStillNeedStock() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                0, 1, 4, 0, 0, 0, 30, 30, 14, 7, 30, false, TODAY));
        assertEquals(ReorderStatus.ORDER_NOW, r.status());
        assertEquals(3, r.suggestedQty()); // 4 waiting - 1 on the way
    }

    @Test
    void waitingOrdersCoveredByIncomingAreFine() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                0, 4, 4, 0, 0, 0, 30, 30, 14, 7, 30, false, TODAY));
        assertEquals(ReorderStatus.NO_SALES, r.status());
    }

    @Test
    void thinHistoryIsOnlyAnEstimate() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                100, 0, 0, 6, 6, 2, 3, 30, 14, 7, 30, false, TODAY));
        assertEquals(ReorderStatus.NOT_ENOUGH_DATA, r.status());
        assertTrue(r.lowConfidence());
        assertEquals(0, r.suggestedQty());
    }

    @Test
    void thinHistoryStillFlagsAnUrgentShortage() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                1, 0, 0, 6, 6, 2, 3, 30, 14, 7, 30, false, TODAY));
        assertEquals(ReorderStatus.ORDER_NOW, r.status());
        assertTrue(r.lowConfidence());
        assertTrue(r.suggestedQty() > 0);
    }

    @Test
    void excludedItemsGetNoSuggestion() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                0, 0, 9, 90, 21, 20, 30, 30, 18, 7, 30, true, TODAY));
        assertEquals(ReorderStatus.EXCLUDED, r.status());
        assertEquals(0, r.suggestedQty());
    }

    @Test
    void trendComparesLastWeekWithTheWindow() {
        assertEquals(ReorderCalculator.Trend.UP, ReorderCalculator.trend(30, 14, 30, 1.0));
        assertEquals(ReorderCalculator.Trend.DOWN, ReorderCalculator.trend(30, 2, 30, 1.0));
        assertEquals(ReorderCalculator.Trend.FLAT, ReorderCalculator.trend(30, 7, 30, 1.0));
        assertEquals(ReorderCalculator.Trend.NONE, ReorderCalculator.trend(30, 14, 10, 3.0)); // too little history
    }

    @Test
    void roundsToSensiblePackSizes() {
        assertEquals(0, ReorderCalculator.roundUp(0));
        assertEquals(7, ReorderCalculator.roundUp(7));
        assertEquals(15, ReorderCalculator.roundUp(11));
        assertEquals(100, ReorderCalculator.roundUp(100));
        assertEquals(110, ReorderCalculator.roundUp(101));
        assertEquals(ReorderCalculator.MAX_QTY, ReorderCalculator.roundUp(Integer.MAX_VALUE));
    }

    @Test
    void tinySalesRateDoesNotProduceAbsurdDayCounts() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                1_000_000, 0, 0, 1, 0, 1, 365, 365, 14, 7, 30, false, TODAY));
        assertEquals(ReorderCalculator.MAX_DAYS, r.daysCovered());
        assertFalse(r.suggestedQty() > 0);
    }

    @Test
    void badInputsAreClampedNotFatal() {
        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                -5, -1, -2, 10, 0, 5, 0, 30, 0, -3, 0, false, null));
        assertEquals(ReorderStatus.ORDER_NOW, r.status()); // nothing in stock, still selling
        assertTrue(r.suggestedQty() > 0);
    }
}
