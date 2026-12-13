package org.example.bean.response;

import org.example.entity.StockBatch;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchViewTest {

    private static StockBatch batch(int number, int purchased, int remaining, String cost) {
        StockBatch b = new StockBatch();
        b.setBatchNumber(number);
        b.setQtyPurchased(purchased);
        b.setQtyRemaining(remaining);
        b.setItemCost(new BigDecimal(cost));
        return b;
    }

    @Test
    void marksOldestBatchWithStockAsSellingNowAndComputesCostTrend() {
        List<BatchView> views = BatchView.ofItem(List.of(
                batch(1, 10, 0, "4.00"),
                batch(2, 10, 6, "5.00"),
                batch(3, 10, 10, "4.50")));

        assertFalse(views.get(0).isSellingNow());
        assertTrue(views.get(1).isSellingNow());
        assertFalse(views.get(2).isSellingNow());

        assertNull(views.get(0).getCostChangePct());
        assertEquals(new BigDecimal("25.0"), views.get(1).getCostChangePct());
        assertEquals(new BigDecimal("-10.0"), views.get(2).getCostChangePct());

        assertEquals(new BigDecimal("50.00"), views.get(1).getTotalCost());
        assertEquals(new BigDecimal("30.00"), views.get(1).getRemainingValue());
        assertEquals(4, views.get(1).getQtySold());
    }
}
