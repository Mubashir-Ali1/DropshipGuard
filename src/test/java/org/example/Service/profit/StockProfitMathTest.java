package org.example.Service.profit;

import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.Service.dropship.DropshipProfitFormulaService.Scope;
import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.DropshipProfitRules;
import org.example.entity.OrderRefund;
import org.example.entity.SalesOrder;
import org.example.enums.RefundType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Structured stock profit formula: columns left out, other charges, extra costs, refunds, old free-text formula. */
class StockProfitMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static DropshipProfitRules.ExtraCost extra(String label, String type, String value) {
        DropshipProfitRules.ExtraCost e = new DropshipProfitRules.ExtraCost();
        e.setId(label.substring(0, 3));
        e.setLabel(label);
        e.setType(type);
        e.setValue(d(value));
        return e;
    }

    /** 2 units sold for 50.00, cost 10.00 each, fees 6.50, label 4.00, other charges 1.50. */
    private static SalesOrder order() {
        SalesOrder o = new SalesOrder();
        o.setClientId("c1");
        o.setQuantity(2);
        o.setSalePrice(d("50.00"));
        o.setEbayFees(d("6.50"));
        o.setShippingCost(d("4.00"));
        o.setOtherCharges(d("1.50"));
        o.setShortageQty(0);
        o.setAllocations(new ArrayList<>(List.of(new BatchAllocation("b1", 1, 2, d("10.00")))));
        return o;
    }

    @Test
    void defaultFormulaSubtractsEveryColumnIncludingOtherCharges() {
        SalesOrder o = order();
        new ProfitCalculator(new ProfitFormulaEvaluator()).apply(o, new Client(), BigDecimal.ZERO);
        // 50 - 20 - 6.50 - 4 - 1.50
        assertEquals(d("18.00"), o.getNetProfit());
        assertEquals(d("1.50"), o.getOtherCosts());
        assertEquals("Sale − Item cost − Marketplace fees − Ad fees − VAT − Shipping − Other charges", o.getProfitFormulaUsed());
    }

    @Test
    void leftOutColumnsAndExtraCosts() {
        DropshipProfitRules r = new DropshipProfitRules();
        r.getDeduct().setShippingCost(false);
        r.getDeduct().setOtherCharges(false);
        r.setExtraCosts(List.of(extra("Promoted listing", "percent", "5"), extra("Packaging", "perUnit", "0.40"), extra("Box tape", "perOrder", "0.25")));
        SalesOrder o = order();
        new ProfitCalculator(new ProfitFormulaEvaluator(), id -> r).apply(o, new Client(), BigDecimal.ZERO);
        // 50 - 20 - 6.50 - (2.50 promoted + 0.80 packaging + 0.25 tape)
        assertEquals(d("19.95"), o.getNetProfit());
        assertEquals(d("3.55"), o.getOtherCosts());
        assertTrue(o.getProfitFormulaUsed().contains("Promoted listing 5% of sale"));
        assertFalse(o.getProfitFormulaUsed().contains("Shipping"));
    }

    @Test
    void percentExtrasFollowTheSaleKeptAfterARefund() {
        DropshipProfitRules r = new DropshipProfitRules();
        r.setExtraCosts(List.of(extra("Promoted listing", "percent", "10")));
        SalesOrder o = order();
        OrderRefund ref = new OrderRefund();
        ref.setType(RefundType.PARTIAL);
        ref.setAmount(d("20.00"));
        ref.setReturnShippingCost(BigDecimal.ZERO);
        ref.setEbayFeeCredit(d("2.60"));
        o.setRefund(ref);
        new ProfitCalculator(new ProfitFormulaEvaluator(), id -> r).apply(o, new Client(), BigDecimal.ZERO);
        // kept 30 - 20 cost - 3.90 fees - 4 label - 1.50 other - 3.00 promoted (10% of 30)
        assertEquals(d("-2.40"), o.getNetProfit());
    }

    @Test
    void savedFormulaWinsOverTheOldFreeTextFormula_andFreeTextStillWorksWithoutOne() {
        Client c = new Client();
        c.setProfitFormula("salePrice - costOfGoods");
        SalesOrder legacy = order();
        new ProfitCalculator(new ProfitFormulaEvaluator()).apply(legacy, c, BigDecimal.ZERO);
        assertEquals(0, d("30.00").compareTo(legacy.getNetProfit()));

        SalesOrder structured = order();
        new ProfitCalculator(new ProfitFormulaEvaluator(), id -> new DropshipProfitRules()).apply(structured, c, BigDecimal.ZERO);
        assertEquals(d("18.00"), structured.getNetProfit());
    }

    @Test
    void stockScopeIgnoresDropshipOnlyChoices() {
        DropshipProfitRules in = new DropshipProfitRules();
        in.setIncludeShippingCharged(false);
        in.getRefundLosses().setEbayFees(true);
        DropshipProfitRules r = DropshipProfitFormulaService.normalize(Scope.STOCK, in);
        assertTrue(r.isIncludeShippingCharged());
        assertTrue(DropshipProfitFormulaService.isDefault(r));
        assertFalse(DropshipProfitFormulaService.isDefault(DropshipProfitFormulaService.normalize(Scope.DROPSHIP, in)));
    }
}
