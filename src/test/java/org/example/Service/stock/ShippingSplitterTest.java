package org.example.Service.stock;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShippingSplitterTest {

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void splitsEquallyPerUnit() {
        // 50 fish, 30 lions, 30 bottles, $44 shipping -> $0.40 per unit
        List<BigDecimal> shares = ShippingSplitter.split(new BigDecimal("44"), List.of(50, 30, 30));
        assertEquals(List.of(new BigDecimal("20.00"), new BigDecimal("12.00"), new BigDecimal("12.00")), shares);
    }

    @Test
    void leftoverCentsStillAddUpExactly() {
        List<BigDecimal> shares = ShippingSplitter.split(new BigDecimal("40"), List.of(50, 30, 30));
        assertEquals(new BigDecimal("40.00"), sum(shares));
        // 40/110 = 0.3636... per unit
        assertEquals(new BigDecimal("18.18"), shares.get(0));
    }

    @Test
    void oddAmountsAcrossManyLines() {
        List<BigDecimal> shares = ShippingSplitter.split(new BigDecimal("10.01"), List.of(1, 1, 1));
        assertEquals(new BigDecimal("10.01"), sum(shares));
    }

    @Test
    void linesWithoutGoodUnitsCarryNothing() {
        List<BigDecimal> shares = ShippingSplitter.split(new BigDecimal("9"), Arrays.asList(0, 3, null));
        assertEquals(List.of(new BigDecimal("0.00"), new BigDecimal("9.00"), new BigDecimal("0.00")), shares);
    }

    @Test
    void noUnitsOrNoShippingGivesZeros() {
        assertEquals(new BigDecimal("0.00"), sum(ShippingSplitter.split(new BigDecimal("9"), List.of(0, 0))));
        assertEquals(new BigDecimal("0.00"), sum(ShippingSplitter.split(null, List.of(5))));
    }

    @Test
    void perUnit() {
        assertEquals(new BigDecimal("0.3636"), ShippingSplitter.perUnit(new BigDecimal("40"), 110));
        assertEquals(new BigDecimal("0.0000"), ShippingSplitter.perUnit(new BigDecimal("40"), 0));
    }
}
