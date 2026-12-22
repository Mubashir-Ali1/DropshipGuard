package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.entity.Item;
import org.example.enums.StockStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** An item with its stock totals across all batches. */
@Data
@NoArgsConstructor
public class ItemStockView {
    private Item item;
    private int totalPurchased;
    private int qtyRemaining;
    private int qtySold;
    /** Units sold to orders that are still waiting for stock. */
    private int backorderedQty;
    /** Value of the remaining units at their landed batch cost. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal stockValue;
    /** Average landed cost of the units still in stock (latest batch cost when nothing is left). */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal averageUnitCost;
    /** Landed unit cost of the most recent batch. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal latestUnitCost;
    private LocalDate lastPurchaseDate;
    /** Batch the next sale takes units from (FIFO). Null when out of stock. */
    private Integer sellingBatchNumber;
    /** Share of all purchased units already sold, 0-100. */
    private int sellThroughPct;
    private int batchCount;
    private int activeBatchCount;
    private StockStatus stockStatus;
    /** Units on purchase orders that have not arrived yet (ordered or in transit). */
    private int incomingQty;
    /** Earliest expected arrival among those orders. */
    private LocalDate nextExpectedDate;
    /** Units written off as damaged on received purchase orders (never in stock). For information only. */
    private int damagedQty;
    /** Unit cost of those written-off units. For information only; not deducted from profit. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal damagedValue;
    /** Damaged units that were kept in stock because they could still be sold. */
    private int damagedSellableQty;
    /** Only filled when a single item is requested. */
    private List<BatchView> batches;
    /** All deliveries of the item together (filled with the batches). */
    @OnlyWith(Perm.STOCK_COSTS)
    private PaybackView payback;
}
