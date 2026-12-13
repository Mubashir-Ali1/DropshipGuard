package org.example.Service.stock;

import org.example.entity.StockBatch;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StockAllocatorTest {

    private static StockBatch batch(String id, int remaining) {
        StockBatch b = new StockBatch();
        b.setId(id);
        b.setQtyPurchased(remaining);
        b.setQtyRemaining(remaining);
        b.setItemCost(BigDecimal.ONE);
        return b;
    }

    @Test
    void takesFromOldestBatchFirst() {
        StockAllocator.Plan plan = StockAllocator.plan(List.of(batch("b1", 5), batch("b2", 10)), 3);
        assertEquals(1, plan.takes().size());
        assertEquals("b1", plan.takes().get(0).batch().getId());
        assertEquals(3, plan.takes().get(0).qty());
        assertEquals(0, plan.shortage());
    }

    @Test
    void spillsIntoNextBatchWhenOldestRunsOut() {
        StockAllocator.Plan plan = StockAllocator.plan(List.of(batch("b1", 2), batch("b2", 10)), 5);
        assertEquals(2, plan.takes().size());
        assertEquals(2, plan.takes().get(0).qty());
        assertEquals(3, plan.takes().get(1).qty());
        assertEquals(5, plan.allocated());
        assertEquals(0, plan.shortage());
    }

    @Test
    void reportsShortageWhenNotEnoughStock() {
        StockAllocator.Plan plan = StockAllocator.plan(List.of(batch("b1", 2), batch("b2", 1)), 5);
        assertEquals(3, plan.allocated());
        assertEquals(2, plan.shortage());
    }

    @Test
    void noStockMeansFullShortage() {
        StockAllocator.Plan plan = StockAllocator.plan(List.of(), 4);
        assertTrue(plan.takes().isEmpty());
        assertEquals(4, plan.shortage());
    }

    @Test
    void skipsEmptyBatches() {
        StockAllocator.Plan plan = StockAllocator.plan(List.of(batch("b1", 0), batch("b2", 3)), 2);
        assertEquals("b2", plan.takes().get(0).batch().getId());
    }

    @Test
    void landedCostSpreadsExtraCostAcrossUnits() {
        StockBatch b = batch("b1", 10);
        b.setItemCost(new BigDecimal("4.00"));
        b.setExtraCost(new BigDecimal("15.00"));
        assertEquals(new BigDecimal("5.5000"), b.landedUnitCost());
    }
}
