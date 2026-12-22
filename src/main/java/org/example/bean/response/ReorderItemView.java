package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.Service.reorder.ReorderCalculator;
import org.example.enums.ReorderStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** One item's reorder suggestion, with everything needed to explain it. */
@Data
@NoArgsConstructor
public class ReorderItemView {
    private String itemId;
    private String itemTitle;
    private String itemNumber;
    private String currency;

    private ReorderStatus status;
    /** Plain-language explanation of the status. */
    private String reason;
    private boolean lowConfidence;

    // ── sales ──
    private int unitsSold;
    private int unitsSold7;
    private int orderCount;
    /** Days of sales data used (the window, or less for a new item). */
    private int dataDays;
    private BigDecimal dailyRate;
    private ReorderCalculator.Trend trend;
    /** Return on everything spent on this item's sales in the window, percent (null = no sales or nothing spent). */
    @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
    private BigDecimal roi;
    /** Profit made on those sales (the client's formula). */
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal windowProfit;
    /** Some of those orders still have an estimated cost (units waiting for stock). */
    private boolean roiEstimated;

    // ── stock ──
    private int stock;
    private int incoming;
    private int backordered;
    /** in stock + incoming - waiting orders */
    private int position;
    private List<String> incomingPurchaseCodes;

    // ── timing ──
    private Integer daysOfStockLeft;
    private Integer daysCovered;
    private LocalDate runOutDate;
    private LocalDate orderByDate;
    private Integer daysUntilOrderBy;

    // ── settings in effect ──
    private int leadTimeDays;
    /** ITEM (set for this item), SUPPLIER (from past deliveries) or DEFAULT. */
    private String leadTimeSource;
    /** Past deliveries the lead time was learned from. */
    private int leadTimeSamples;
    private int safetyDays;
    private int coverDays;
    private boolean excluded;
    private String excludedReason;
    /** True when any setting is overridden for this item. */
    private boolean customSettings;

    // ── the suggestion ──
    private int reorderPoint;
    private int targetStock;
    private int suggestedQty;
    /** Last price per unit paid to the supplier (without shipping); used to pre-fill a purchase. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal lastUnitPrice;
    /** Last real cost per unit (with its share of shipping); used for the spend estimate. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal lastRealCost;
    /** suggestedQty x last real cost; null when the item has never been bought. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal estimatedCost;

    // ── supplier (for grouping and pre-filling a purchase) ──
    private String supplierName;
    private String supplierContact;
    private String supplierPhone;
    private String supplierEmail;
    private String supplierLink;
}
