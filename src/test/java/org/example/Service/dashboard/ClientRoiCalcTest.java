package org.example.Service.dashboard;

import org.example.Service.dropship.DropshipProfitMath;
import org.example.bean.response.ClientDetailView.RoiMonth;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipRefund;
import org.example.entity.SupplierClaim;
import org.example.enums.RefundType;
import org.example.enums.SupplierClaimStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientRoiCalcTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static DropshipOrder order(String status) {
        DropshipOrder o = new DropshipOrder();
        o.setStatus(status);
        o.setItemPrice(d("20"));
        o.setQuantity(2);
        o.setShippingCharged(d("3"));
        o.setProductCost(d("15"));
        o.setShippingCost(d("4"));
        o.setEbayFees(d("5"));
        o.setOtherCharges(d("1"));
        return o;
    }

    @Test
    void vaTakesTheirShareOfAProfitOnly() {
        assertEquals(d("30.00"), ClientRoiCalc.vaShare(d("100"), 30));
        assertEquals(d("70.00"), ClientRoiCalc.clientProfit(d("100"), 30));
        // a loss stays with the client
        assertEquals(d("0.00"), ClientRoiCalc.vaShare(d("-20"), 30));
        assertEquals(d("-20.00"), ClientRoiCalc.clientProfit(d("-20"), 30));
        assertEquals(d("100.00"), ClientRoiCalc.clientProfit(d("100"), 0));
    }

    @Test
    void roiNeedsCosts() {
        assertEquals(d("35.0"), ClientRoiCalc.roi(d("70"), d("200")));
        assertEquals(d("-10.0"), ClientRoiCalc.roi(d("-20"), d("200")));
        assertNull(ClientRoiCalc.roi(d("70"), BigDecimal.ZERO));
        assertNull(ClientRoiCalc.roi(d("70"), null));
    }

    @Test
    void dropshipCostsAreWhatTheFormulaSubtracted() {
        // 15 + 4 + 5 + 1; profit 18 of a 43 sale
        assertEquals(d("25.00"), DropshipProfitMath.roiCost(order("Delivered"), null));
        assertEquals(d("0.00"), DropshipProfitMath.roiCost(order("Cancelled"), null));
        // refunded without details: item, shipping and other charges are lost, the eBay fee comes back
        assertEquals(d("20.00"), DropshipProfitMath.roiCost(order("Refunded"), null));

        DropshipOrder full = order("Refunded");
        DropshipRefund f = new DropshipRefund();
        f.setType(RefundType.FULL);
        f.setAmount(d("43"));
        f.setReturnShippingCost(d("3"));
        f.setEbayFeeCredit(d("5"));
        full.setRefund(f);
        // 15 + 4 + 1 + (5 − 5 credit) + 3 label
        assertEquals(d("23.00"), DropshipProfitMath.roiCost(full, null));
        assertEquals(d("-23.00"), DropshipProfitMath.profit(full, null));

        // money back from the supplier is a return, not a lower cost
        DropshipOrder claimed = order("Delivered");
        SupplierClaim c = new SupplierClaim();
        c.setStatus(SupplierClaimStatus.RECOVERED);
        c.setAmount(d("10"));
        claimed.setSupplierClaim(c);
        assertEquals(d("28.00"), DropshipProfitMath.profit(claimed, null));
        assertEquals(d("25.00"), DropshipProfitMath.roiCost(claimed, null));
    }

    @Test
    void twelveMonthsEndingWithThePeriod() {
        LocalDate to = LocalDate.of(2026, 12, 14);
        assertEquals(LocalDate.of(2026, 1, 1), ClientRoiCalc.trendStart(to));
        ClientRoiCalc.Months m = new ClientRoiCalc.Months();
        m.add(LocalDate.of(2026, 12, 3), d("30"), d("100"), true, false);
        m.add(LocalDate.of(2026, 12, 9), d("10"), d("60"), true, true);
        m.add(LocalDate.of(2026, 11, 15), d("-12"), d("80"), true, false);
        m.add(LocalDate.of(2026, 11, 16), d("0"), d("0"), false, false);
        List<RoiMonth> rows = m.rows(to, 25);

        assertEquals(12, rows.size());
        assertEquals(LocalDate.of(2026, 1, 1), rows.get(0).getMonth());
        assertNull(rows.get(0).getRoi());
        assertEquals(0, rows.get(0).getOrders());

        RoiMonth nov = rows.get(10);
        assertEquals(1, nov.getOrders());
        assertEquals(d("-15.0"), nov.getRoi());
        assertEquals(d("-15.0"), nov.getClientRoi());
        assertFalse(nov.isPartial());

        RoiMonth dec = rows.get(11);
        assertEquals(2, dec.getOrders());
        assertEquals(d("160.00"), dec.getCost());
        assertEquals(d("40.00"), dec.getProfit());
        assertEquals(d("30.00"), dec.getClientProfit());
        assertEquals(d("25.0"), dec.getRoi());
        assertEquals(d("18.8"), dec.getClientRoi());
        assertTrue(dec.isPartial());
        assertTrue(dec.isEstimated());

        assertFalse(m.rows(LocalDate.of(2026, 11, 30), 25).get(11).isPartial());
    }
}
