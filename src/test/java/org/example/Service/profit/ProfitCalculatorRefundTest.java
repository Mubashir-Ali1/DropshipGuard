package org.example.Service.profit;

import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.OrderRefund;
import org.example.entity.SalesOrder;
import org.example.enums.RefundType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Profit after a refund, with the default formula: salePrice - costOfGoods - ebayFees - shipping. */
class ProfitCalculatorRefundTest {

    private final ProfitCalculator calculator = new ProfitCalculator(new ProfitFormulaEvaluator());
    private Client client;
    private SalesOrder order;

    @BeforeEach
    void setUp() {
        client = new Client();
        // 1 unit sold for 30.00 (incl. shipping charged to the buyer), unit cost 10.00, fees 4.00, label out 5.00
        order = new SalesOrder();
        order.setQuantity(1);
        order.setSalePrice(new BigDecimal("30.00"));
        order.setEbayFees(new BigDecimal("4.00"));
        order.setShippingCost(new BigDecimal("5.00"));
        order.setShortageQty(0);
        order.setAllocations(new ArrayList<>(List.of(new BatchAllocation("b1", 1, 1, new BigDecimal("10.00")))));
    }

    @Test
    void saleWithoutRefund() {
        calculator.apply(order, client, BigDecimal.ZERO);
        assertEquals(new BigDecimal("11.00"), order.getNetProfit());
    }

    @Test
    void fullRefundItemBackInStock_lossIsFeesShippingAndReturnLabel() {
        OrderRefund r = refund(RefundType.FULL, "30.00", 1, "6.00", "3.50");
        r.setRestocked(new ArrayList<>(List.of(new BatchAllocation("b1", 1, 1, new BigDecimal("10.00")))));
        r.setQtyRestocked(1);
        order.setRefund(r);
        calculator.apply(order, client, BigDecimal.ZERO);
        // 0 kept - 0 cost - (4.00 - 3.50) fees - (5.00 + 6.00) shipping = -11.50
        assertEquals(new BigDecimal("-11.50"), order.getNetProfit());
        assertEquals(new BigDecimal("0.00"), order.getCostOfGoods());
        assertEquals(new BigDecimal("10.00"), r.getRestockedCost());
    }

    @Test
    void fullRefundItemWrittenOff_costIsAlsoLost() {
        order.setRefund(refund(RefundType.FULL, "30.00", 1, "6.00", "0"));
        calculator.apply(order, client, BigDecimal.ZERO);
        // 0 - 10.00 - 4.00 - 11.00 = -25.00
        assertEquals(new BigDecimal("-25.00"), order.getNetProfit());
    }

    @Test
    void partialRefundBuyerKeepsItem() {
        order.setRefund(refund(RefundType.PARTIAL, "8.00", 0, "0", "1.00"));
        calculator.apply(order, client, BigDecimal.ZERO);
        // 22.00 - 10.00 - 3.00 - 5.00 = 4.00
        assertEquals(new BigDecimal("4.00"), order.getNetProfit());
    }

    @Test
    void batchCostCorrectionFlowsIntoRestockedCost() {
        OrderRefund r = refund(RefundType.FULL, "30.00", 1, "0", "0");
        r.setRestocked(new ArrayList<>(List.of(new BatchAllocation("b1", 1, 1, new BigDecimal("10.00")))));
        r.setQtyRestocked(1);
        order.setRefund(r);
        order.getAllocations().get(0).setUnitCost(new BigDecimal("12.00"));
        calculator.apply(order, client, BigDecimal.ZERO);
        assertEquals(new BigDecimal("12.00"), r.getRestockedCost());
        assertEquals(new BigDecimal("-9.00"), order.getNetProfit());
    }

    private static OrderRefund refund(RefundType type, String amount, int returned, String label, String credit) {
        OrderRefund r = new OrderRefund();
        r.setType(type);
        r.setAmount(new BigDecimal(amount));
        r.setItemReturned(returned > 0);
        r.setQtyReturned(returned);
        r.setReturnShippingCost(new BigDecimal(label));
        r.setEbayFeeCredit(new BigDecimal(credit));
        return r;
    }
}
