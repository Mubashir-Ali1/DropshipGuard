package org.example.Service.profit;

import org.example.common.BusinessException;
import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.DropshipProfitRules;
import org.example.entity.OrderRefund;
import org.example.entity.SalesOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Fills an order's cost of goods and net profit using the client's profit formula:
 * the structured formula saved on Stock orders (or the default one), or — for clients set up earlier through the API —
 * the old free-text formula ({@link Client#getProfitFormula()}) as long as no structured formula was saved.
 */
@Component
public class ProfitCalculator {

    private final ProfitFormulaEvaluator evaluator;
    private final StockRulesSource rulesSource;

    /** Without saved formulas (tests): default structured formula or the client's free-text one. */
    public ProfitCalculator(ProfitFormulaEvaluator evaluator) {
        this(evaluator, clientId -> null);
    }

    @Autowired
    public ProfitCalculator(ProfitFormulaEvaluator evaluator, StockRulesSource rulesSource) {
        this.evaluator = evaluator;
        this.rulesSource = rulesSource;
    }

    /**
     * @param estimatedUnitCost cost used for units sold without stock (shortage); usually the latest batch cost
     */
    public void apply(SalesOrder order, Client client, BigDecimal estimatedUnitCost) {
        String clientId = order.getClientId() != null ? order.getClientId() : client == null ? null : client.getId();
        apply(order, client, estimatedUnitCost, rulesSource.rulesFor(clientId));
    }

    /**
     * @param savedRules the client's saved stock formula, or null when it has none (then the free-text formula, if
     *                   the client has one, else the default structured formula)
     */
    public void apply(SalesOrder order, Client client, BigDecimal estimatedUnitCost, DropshipProfitRules savedRules) {
        BigDecimal cost = BigDecimal.ZERO;
        if (order.getAllocations() != null) {
            for (BatchAllocation a : order.getAllocations()) {
                cost = cost.add(nz(a.getUnitCost()).multiply(BigDecimal.valueOf(a.getQty())));
            }
        }
        int shortage = order.getShortageQty() == null ? 0 : order.getShortageQty();
        if (shortage > 0) {
            cost = cost.add(nz(estimatedUnitCost).multiply(BigDecimal.valueOf(shortage)));
        }
        int qty = order.getQuantity() == null ? 0 : order.getQuantity();
        BigDecimal unitCost = qty > 0 ? cost.divide(BigDecimal.valueOf(qty), 4, RoundingMode.HALF_UP) : BigDecimal.ZERO;

        // A refund changes every input: less money kept, restocked units cost nothing, fees partly credited,
        // and the return label is extra shipping. The client's own formula then runs on those net values,
        // so it needs no special refund variables.
        BigDecimal sale = order.getSalePrice();
        BigDecimal fees = order.getEbayFees();
        BigDecimal shipping = order.getShippingCost();
        int qtyKept = qty;
        OrderRefund refund = order.getRefund();
        if (refund != null) {
            BigDecimal restockedCost = restockedCost(order, refund);
            refund.setRestockedCost(restockedCost.setScale(2, RoundingMode.HALF_UP));
            cost = cost.subtract(restockedCost).max(BigDecimal.ZERO);
            qtyKept = Math.max(0, qty - refund.restockedQty());
            sale = order.netRevenue();
            fees = nz(fees).subtract(nz(refund.getEbayFeeCredit())).max(BigDecimal.ZERO);
            shipping = nz(shipping).add(nz(refund.getReturnShippingCost()));
        }
        BigDecimal costOfGoods = cost.setScale(2, RoundingMode.HALF_UP);

        order.setCostOfGoods(costOfGoods);
        order.setProfitEstimated(shortage > 0);
        String freeText = client == null ? null : client.getProfitFormula();
        BigDecimal adFees = nz(order.getAdFees()).max(BigDecimal.ZERO);
        BigDecimal vat = vatKept(order, sale);
        if (savedRules != null || freeText == null || freeText.isBlank()) {
            DropshipProfitRules rules = savedRules != null ? savedRules : new DropshipProfitRules();
            StockProfitMath.Result res = StockProfitMath.compute(rules, sale, qty, costOfGoods, fees, adFees, vat, shipping,
                    order.getOtherCharges());
            order.setNetProfit(res.profit());
            order.setOtherCosts(res.otherCosts());
            order.setProfitFormulaUsed(StockProfitMath.sentence(rules));
            order.setProfitError(null);
            return;
        }

        String formula = ProfitFormulaEvaluator.effectiveFormula(freeText);
        order.setOtherCosts(BigDecimal.ZERO);
        ProfitInputs inputs = new ProfitInputs(sale, qtyKept, unitCost, cost, fees,
                shipping, BigDecimal.valueOf(client == null ? 0 : client.getClientProfitShare()));

        order.setProfitFormulaUsed(formula);
        try {
            // The old free-text formulas have no ad fee or VAT variable: those are real costs, so they come off after.
            order.setNetProfit(evaluator.evaluate(formula, inputs).subtract(adFees).subtract(vat).setScale(2, RoundingMode.HALF_UP));
            order.setProfitError(null);
        } catch (BusinessException | ArithmeticException ex) {
            // A bad formula must not block recording the order; the error is shown on the order instead.
            order.setNetProfit(null);
            order.setProfitError(ex.getMessage());
        }
    }

    /** The order's VAT on the sale kept: lowered in proportion by a refund, none after a full one. */
    public static BigDecimal vatKept(SalesOrder order, BigDecimal saleKept) {
        BigDecimal vat = nz(order.getVat()).max(BigDecimal.ZERO);
        BigDecimal sale = nz(order.getSalePrice());
        if (vat.signum() == 0 || order.getRefund() == null) {
            return vat;
        }
        if (sale.signum() <= 0 || nz(saleKept).signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return vat.multiply(saleKept).divide(sale, 2, RoundingMode.HALF_UP).min(vat);
    }

    /** Cost of the units that went back into stock, at the batch cost the order currently carries for them. */
    private static BigDecimal restockedCost(SalesOrder order, OrderRefund refund) {
        BigDecimal total = BigDecimal.ZERO;
        if (refund.getRestocked() == null) {
            return total;
        }
        for (BatchAllocation r : refund.getRestocked()) {
            BigDecimal unit = r.getUnitCost();
            if (order.getAllocations() != null) {
                for (BatchAllocation a : order.getAllocations()) {
                    if (java.util.Objects.equals(a.getBatchId(), r.getBatchId()) && a.getUnitCost() != null) {
                        unit = a.getUnitCost();
                        r.setUnitCost(unit);
                        break;
                    }
                }
            }
            total = total.add(nz(unit).multiply(BigDecimal.valueOf(r.getQty() == null ? 0 : r.getQty())));
        }
        return total;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
