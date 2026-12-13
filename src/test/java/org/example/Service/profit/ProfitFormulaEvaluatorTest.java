package org.example.Service.profit;

import org.example.common.BusinessException;
import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.SalesOrder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfitFormulaEvaluatorTest {

    private final ProfitFormulaEvaluator evaluator = new ProfitFormulaEvaluator();

    private static ProfitInputs inputs() {
        // sale 100, 2 units at 20 each, fees 13, shipping 7, share 30%
        return new ProfitInputs(new BigDecimal("100"), 2, new BigDecimal("20"), new BigDecimal("40"),
                new BigDecimal("13"), new BigDecimal("7"), new BigDecimal("30"));
    }

    @Test
    void defaultFormula() {
        assertEquals(new BigDecimal("40.00"), evaluator.evaluate(null, inputs()));
    }

    @Test
    void customFormulaWithPercentage() {
        String f = "(salePrice - costOfGoods - ebayFees - shipping) * clientProfitShare / 100";
        evaluator.validate(f);
        assertEquals(new BigDecimal("12.00"), evaluator.evaluate(f, inputs()));
    }

    @Test
    void divisionKeepsDecimals() {
        assertEquals(new BigDecimal("33.33"), evaluator.evaluate("salePrice / 3", inputs()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "T(java.lang.Runtime).getRuntime()",
            "new java.io.File('x')",
            "salePrice.negate()",
            "salePrice; 1",
            "unknownVar + 1",
            "salePrice + 'a'",
            "#this",
            "1..2",
            ""
    })
    void rejectsUnsafeOrInvalidFormulas(String formula) {
        assertThrows(BusinessException.class, () -> evaluator.validate(formula));
    }

    @Test
    void rejectsSyntaxErrors() {
        assertThrows(BusinessException.class, () -> evaluator.validate("salePrice - (costOfGoods"));
    }

    @Test
    void calculatorUsesBatchCostsAndEstimatesShortage() {
        SalesOrder order = new SalesOrder();
        order.setQuantity(3);
        order.setSalePrice(new BigDecimal("90"));
        order.setEbayFees(new BigDecimal("10"));
        order.setShippingCost(new BigDecimal("5"));
        order.setAllocations(List.of(
                new BatchAllocation("b1", 1, 1, new BigDecimal("10")),
                new BatchAllocation("b2", 2, 1, new BigDecimal("12"))));
        order.setShortageQty(1);

        new ProfitCalculator(evaluator).apply(order, new Client(), new BigDecimal("12"));

        assertEquals(new BigDecimal("34.00"), order.getCostOfGoods());
        assertEquals(new BigDecimal("41.00"), order.getNetProfit()); // 90 - 34 - 10 - 5
        assertTrue(order.isProfitEstimated());
    }

    @Test
    void calculatorRecordsErrorInsteadOfFailing() {
        SalesOrder order = new SalesOrder();
        order.setQuantity(1);
        order.setSalePrice(new BigDecimal("10"));
        Client client = new Client();
        client.setProfitFormula("salePrice / ebayFees"); // fees are zero
        new ProfitCalculator(evaluator).apply(order, client, BigDecimal.ZERO);
        assertNull(order.getNetProfit());
        assertTrue(order.getProfitError() != null);
    }
}
