package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.entity.StockBatch;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** A batch plus its computed values. */
@Data
@NoArgsConstructor
public class BatchView {
    private StockBatch batch;
    private int qtySold;
    /** Unit cost plus this unit's share of the batch's extra cost. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal landedUnitCost;
    /** Remaining units x landed unit cost. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal remainingValue;
    /** Total paid for the batch (units x unit cost + extra cost). */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal totalCost;
    /** True for the batch the next sale will take units from (oldest batch with stock). */
    private boolean sellingNow;
    /** Landed unit cost change versus the previous batch, in percent. Null for the first batch. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal costChangePct;
    /** Ordered units that never arrived (purchase-order batches only). */
    private int qtyShort;
    /** Money put in, money back from sales so far, payback and ROI (filled when an item's details are loaded). */
    @OnlyWith(Perm.STOCK_COSTS)
    private PaybackView payback;

    public static BatchView of(StockBatch batch) {
        BatchView view = new BatchView();
        view.setQtyShort(batch.qtyShort());
        int remaining = batch.getQtyRemaining() == null ? 0 : batch.getQtyRemaining();
        int purchased = batch.getQtyPurchased() == null ? 0 : batch.getQtyPurchased();
        BigDecimal unit = batch.getItemCost() == null ? BigDecimal.ZERO : batch.getItemCost();
        BigDecimal extra = batch.getExtraCost() == null ? BigDecimal.ZERO : batch.getExtraCost();
        view.setBatch(batch);
        view.setQtySold(batch.qtySold());
        view.setLandedUnitCost(batch.landedUnitCost());
        view.setRemainingValue(batch.landedUnitCost().multiply(BigDecimal.valueOf(remaining)).setScale(2, RoundingMode.HALF_UP));
        view.setTotalCost(unit.multiply(BigDecimal.valueOf(purchased)).add(extra).setScale(2, RoundingMode.HALF_UP));
        return view;
    }

    /**
     * @param fifoOrdered batches of one item, oldest first (purchase date, then batch number)
     */
    public static List<BatchView> ofItem(List<StockBatch> fifoOrdered) {
        List<BatchView> views = new ArrayList<>();
        boolean sellingMarked = false;
        BatchView previous = null;
        for (StockBatch batch : fifoOrdered) {
            BatchView view = of(batch);
            if (!sellingMarked && batch.getQtyRemaining() != null && batch.getQtyRemaining() > 0) {
                view.setSellingNow(true);
                sellingMarked = true;
            }
            if (previous != null && previous.getLandedUnitCost().signum() > 0) {
                view.setCostChangePct(view.getLandedUnitCost().subtract(previous.getLandedUnitCost())
                        .multiply(BigDecimal.valueOf(100))
                        .divide(previous.getLandedUnitCost(), 1, RoundingMode.HALF_UP));
            }
            views.add(view);
            previous = view;
        }
        return views;
    }
}
