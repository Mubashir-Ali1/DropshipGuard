package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.Service.stock.ShippingSplitter;
import org.example.entity.PurchaseOrder;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.StockBatch;
import org.example.enums.PurchaseOrderStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * A purchase order plus its computed totals. Before receipt, shipping is previewed over the ordered
 * units; after receipt it is split over the good units that actually arrived.
 */
@Data
@NoArgsConstructor
public class PurchaseOrderView {
    private PurchaseOrder purchaseOrder;
    private String statusLabel;
    private int lineCount;
    private int totalOrdered;
    /** Good units that arrived. */
    private int totalReceived;
    /** Damaged units kept in stock because they can still be sold. */
    private int totalDamagedSellable;
    /** Damaged units written off (not in stock). */
    private int totalDamaged;
    /** Ordered units that never arrived. */
    private int totalShort;
    /** Units that arrived beyond what was ordered. */
    private int totalExtra;
    /** Units x unit cost, as ordered. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal goodsTotal;
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal shippingCost;
    /** Goods + shipping. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal grandTotal;
    /** Shipping carried by each unit. */
    private BigDecimal shippingPerUnit;
    /** Cost of the written-off damaged units (lost money). */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal damagedValue;
    /** Cost of the units that never arrived (worth claiming from the supplier). */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal shortValue;
    /** Expected date passed and the order has not arrived. */
    private boolean late;
    private int daysLate;
    /** Units already sold from this order's batches. */
    private int soldUnits;
    /** Received and nothing sold yet, so the receipt can be undone. */
    private boolean canUndoReceive;
    private List<LineView> lines;
    /** Received purchases: money put in, money back from sales so far, payback and ROI. */
    @OnlyWith(Perm.STOCK_COSTS)
    private PaybackView payback;

    @Data
    @NoArgsConstructor
    public static class LineView {
        private PurchaseOrderLine line;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal lineTotal;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal shippingShare;
        /** Unit cost plus the unit's shipping share. */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal landedUnitCost;
        private int qtyShort;
        private int qtyExtra;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal damagedValue;
        /** From the batch: units sold and still in stock. */
        private int qtySold;
        private int qtyRemaining;
        /** Received lines: this delivery's payback. */
        @OnlyWith(Perm.STOCK_COSTS)
        private PaybackView payback;
    }

    public static PurchaseOrderView of(PurchaseOrder po, Map<String, StockBatch> batchesById, LocalDate today) {
        PurchaseOrderView view = new PurchaseOrderView();
        boolean received = po.getStatus() == PurchaseOrderStatus.RECEIVED;
        List<PurchaseOrderLine> lines = po.getLines() == null ? List.of() : po.getLines();
        BigDecimal shipping = po.getShippingCost() == null ? BigDecimal.ZERO : po.getShippingCost();

        List<Integer> basis = lines.stream()
                .map(l -> received ? nz(l.getQtyReceived()) + nz(l.getQtyDamagedSellable()) : nz(l.getQtyOrdered())).toList();
        List<BigDecimal> shares = ShippingSplitter.split(shipping, basis);

        BigDecimal goods = BigDecimal.ZERO;
        BigDecimal damagedValue = BigDecimal.ZERO;
        BigDecimal shortValue = BigDecimal.ZERO;
        List<LineView> lineViews = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            PurchaseOrderLine line = lines.get(i);
            BigDecimal unit = line.getUnitCost() == null ? BigDecimal.ZERO : line.getUnitCost();
            int ordered = nz(line.getQtyOrdered());
            int good = nz(line.getQtyReceived());
            int sellable = nz(line.getQtyDamagedSellable());
            int damaged = nz(line.getQtyDamaged());
            int arrived = good + sellable + damaged;

            LineView lv = new LineView();
            lv.setLine(line);
            lv.setLineTotal(unit.multiply(BigDecimal.valueOf(ordered)).setScale(2, RoundingMode.HALF_UP));
            lv.setShippingShare(shares.get(i));
            int units = basis.get(i);
            lv.setLandedUnitCost(units > 0
                    ? unit.add(shares.get(i).divide(BigDecimal.valueOf(units), 4, RoundingMode.HALF_UP)).setScale(4, RoundingMode.HALF_UP)
                    : unit.setScale(4, RoundingMode.HALF_UP));
            if (received) {
                lv.setQtyShort(Math.max(0, ordered - arrived));
                lv.setQtyExtra(Math.max(0, arrived - ordered));
                lv.setDamagedValue(unit.multiply(BigDecimal.valueOf(damaged)).setScale(2, RoundingMode.HALF_UP));
                StockBatch batch = line.getBatchId() == null ? null : batchesById.get(line.getBatchId());
                if (batch != null) {
                    lv.setQtySold(batch.qtySold());
                    lv.setQtyRemaining(nz(batch.getQtyRemaining()));
                }
                view.totalReceived += good;
                view.totalDamagedSellable += sellable;
                view.totalDamaged += damaged;
                view.totalShort += lv.getQtyShort();
                view.totalExtra += lv.getQtyExtra();
                view.soldUnits += lv.getQtySold();
                damagedValue = damagedValue.add(lv.getDamagedValue());
                shortValue = shortValue.add(unit.multiply(BigDecimal.valueOf(lv.getQtyShort())));
            } else {
                lv.setDamagedValue(BigDecimal.ZERO.setScale(2));
            }
            view.totalOrdered += ordered;
            goods = goods.add(lv.getLineTotal());
            lineViews.add(lv);
        }

        view.setPurchaseOrder(po);
        view.setStatusLabel(po.getStatus() == null ? "" : po.getStatus().getLabel());
        view.setLineCount(lines.size());
        view.setLines(lineViews);
        view.setGoodsTotal(goods.setScale(2, RoundingMode.HALF_UP));
        view.setShippingCost(shipping.setScale(2, RoundingMode.HALF_UP));
        view.setGrandTotal(goods.add(shipping).setScale(2, RoundingMode.HALF_UP));
        view.setShippingPerUnit(ShippingSplitter.perUnit(shipping, basis.stream().mapToLong(Integer::longValue).sum()));
        view.setDamagedValue(damagedValue.setScale(2, RoundingMode.HALF_UP));
        view.setShortValue(shortValue.setScale(2, RoundingMode.HALF_UP));
        view.setCanUndoReceive(received && view.soldUnits == 0);
        if (po.getStatus() != null && po.getStatus().isOpen() && po.getExpectedDate() != null
                && today != null && po.getExpectedDate().isBefore(today)) {
            view.setLate(true);
            view.setDaysLate((int) ChronoUnit.DAYS.between(po.getExpectedDate(), today));
        }
        return view;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
