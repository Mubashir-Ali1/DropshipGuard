package org.example.Service.stock;

import org.junit.jupiter.api.Test;

import static org.example.enums.StockAlertType.LOW_STOCK;
import static org.example.enums.StockAlertType.OUT_OF_STOCK;
import static org.example.enums.StockAlertType.OVERSOLD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StockAlertEvaluatorTest {

    @Test
    void lowStockOnlyWhenCrossingThreshold() {
        assertEquals(LOW_STOCK, StockAlertEvaluator.decide(5, 6, 5, 0));
        assertEquals(LOW_STOCK, StockAlertEvaluator.decide(5, 9, 3, 0));
        assertNull(StockAlertEvaluator.decide(5, 5, 4, 0)); // already below: no repeat
        assertNull(StockAlertEvaluator.decide(5, 10, 8, 0));
        assertNull(StockAlertEvaluator.decide(null, 6, 1, 0));
    }

    @Test
    void outOfStockAndOversold() {
        assertEquals(OUT_OF_STOCK, StockAlertEvaluator.decide(5, 2, 0, 0));
        assertEquals(OVERSOLD, StockAlertEvaluator.decide(5, 2, 0, 3));
        assertEquals(OVERSOLD, StockAlertEvaluator.decide(null, 0, 0, 1));
    }
}
