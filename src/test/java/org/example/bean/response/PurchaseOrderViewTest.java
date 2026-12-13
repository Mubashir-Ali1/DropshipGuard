package org.example.bean.response;

import org.example.entity.PurchaseOrder;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.StockBatch;
import org.example.enums.PurchaseOrderStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PurchaseOrderViewTest {

    private static PurchaseOrderLine line(String title, int ordered, String cost) {
        PurchaseOrderLine l = new PurchaseOrderLine();
        l.setLineId(title);
        l.setItemTitle(title);
        l.setQtyOrdered(ordered);
        l.setUnitCost(new BigDecimal(cost));
        return l;
    }

    private static PurchaseOrder order(PurchaseOrderStatus status, String shipping, PurchaseOrderLine... lines) {
        PurchaseOrder po = new PurchaseOrder();
        po.setCode("PO-0001");
        po.setStatus(status);
        po.setShippingCost(new BigDecimal(shipping));
        po.setLines(List.of(lines));
        return po;
    }

    @Test
    void beforeReceiptShippingIsPreviewedOverOrderedUnits() {
        PurchaseOrder po = order(PurchaseOrderStatus.ORDERED, "44",
                line("Fish", 50, "5"), line("Lion", 30, "2"), line("Bottle", 30, "3"));
        PurchaseOrderView v = PurchaseOrderView.of(po, Map.of(), LocalDate.now());

        assertEquals(110, v.getTotalOrdered());
        assertEquals(new BigDecimal("400.00"), v.getGoodsTotal());
        assertEquals(new BigDecimal("444.00"), v.getGrandTotal());
        assertEquals(new BigDecimal("0.4000"), v.getShippingPerUnit());
        assertEquals(new BigDecimal("5.4000"), v.getLines().get(0).getLandedUnitCost());
        assertEquals(new BigDecimal("2.4000"), v.getLines().get(1).getLandedUnitCost());
    }

    @Test
    void afterReceiptShippingIsSpreadOverGoodUnitsOnly() {
        PurchaseOrderLine fish = line("Fish", 50, "5");
        fish.setQtyReceived(40);   // 40 good
        fish.setQtyDamaged(6);     // 6 damaged, 4 missing
        fish.setBatchId("b1");
        PurchaseOrderLine lion = line("Lion", 30, "2");
        lion.setQtyReceived(30);
        lion.setQtyDamaged(0);
        PurchaseOrder po = order(PurchaseOrderStatus.RECEIVED, "35", fish, lion);

        StockBatch batch = new StockBatch();
        batch.setQtyPurchased(40);
        batch.setQtyRemaining(37);
        PurchaseOrderView v = PurchaseOrderView.of(po, Map.of("b1", batch), LocalDate.now());

        assertEquals(70, v.getTotalReceived());
        assertEquals(6, v.getTotalDamaged());
        assertEquals(4, v.getTotalShort());
        assertEquals(new BigDecimal("0.5000"), v.getShippingPerUnit()); // 35 / 70 good units
        assertEquals(new BigDecimal("5.5000"), v.getLines().get(0).getLandedUnitCost());
        assertEquals(new BigDecimal("30.00"), v.getDamagedValue());
        assertEquals(new BigDecimal("20.00"), v.getShortValue());
        assertEquals(3, v.getSoldUnits());
        assertFalse(v.isCanUndoReceive());
    }

    @Test
    void damagedSellableUnitsStayInStockAndCarryShipping() {
        PurchaseOrderLine fish = line("Fish", 50, "5");
        fish.setQtyReceived(40);          // 40 good
        fish.setQtyDamagedSellable(5);    // 5 damaged but sellable -> in stock
        fish.setQtyDamaged(3);            // 3 written off, 2 missing
        PurchaseOrderLine lion = line("Lion", 30, "2");
        lion.setQtyReceived(30);
        PurchaseOrder po = order(PurchaseOrderStatus.RECEIVED, "37.50", fish, lion);
        PurchaseOrderView v = PurchaseOrderView.of(po, Map.of(), LocalDate.now());

        assertEquals(40 + 30, v.getTotalReceived());
        assertEquals(5, v.getTotalDamagedSellable());
        assertEquals(3, v.getTotalDamaged());
        assertEquals(2, v.getTotalShort());
        assertEquals(new BigDecimal("0.5000"), v.getShippingPerUnit()); // 37.50 / 75 units in stock
        assertEquals(new BigDecimal("22.50"), v.getLines().get(0).getShippingShare()); // 45 units
        assertEquals(new BigDecimal("15.00"), v.getDamagedValue()); // only written-off units
        assertEquals(new BigDecimal("10.00"), v.getShortValue());
    }

    @Test
    void openOrderPastExpectedDateIsLate() {
        PurchaseOrder po = order(PurchaseOrderStatus.IN_TRANSIT, "0", line("Fish", 1, "1"));
        po.setExpectedDate(LocalDate.of(2026, 1, 1));
        PurchaseOrderView v = PurchaseOrderView.of(po, Map.of(), LocalDate.of(2026, 1, 4));
        assertTrue(v.isLate());
        assertEquals(3, v.getDaysLate());
    }

    @Test
    void statusMoves() {
        assertTrue(PurchaseOrderStatus.ORDERED.canMoveTo(PurchaseOrderStatus.IN_TRANSIT));
        assertTrue(PurchaseOrderStatus.CANCELLED.canMoveTo(PurchaseOrderStatus.ORDERED));
        assertFalse(PurchaseOrderStatus.RECEIVED.canMoveTo(PurchaseOrderStatus.CANCELLED));
        assertFalse(PurchaseOrderStatus.ORDERED.canMoveTo(PurchaseOrderStatus.RECEIVED));
    }
}
