package org.example.bean.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** Everything the stock dashboard shows for one client and period. Amounts are in {@link #currency}. */
@Data
@NoArgsConstructor
public class StockDashboardView {
    private String clientId;
    private String clientName;
    /** The VA's share of profit for this client, percent: 100 minus the client's share (Client.clientProfitShare). */
    @OnlyWith(Perm.SEE_AGREEMENT)
    private int profitSharePct;
    /** The client's ROI target, percent (Client.roiTarget, default 25). */
    private int roiTarget = 25;
    private String currency;
    private LocalDate from;
    private LocalDate to;
    private long days;
    private LocalDate previousFrom;
    private LocalDate previousTo;
    private LocalDateTime generatedAt;

    private int itemCount;
    private boolean noSalesInPeriod;
    /** Orders/items in another currency than the client's are left out of the money figures. */
    private int otherCurrencyOrders;
    private int otherCurrencyItems;

    private Kpis current;
    private Kpis previous;

    // ── stock ──
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal stockValueNow;
    private int stockUnitsNow;
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal avgStockValue;
    /** SNAPSHOTS (exact daily records) or ESTIMATE (start and end of the period). */
    private String avgStockSource;
    private BigDecimal turnover;
    private Integer daysOfInventory;
    @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
    private BigDecimal gmroi;
    private Integer sellThrough;

    // ── purchases ──
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal cashOnTheWay;
    private int unitsOnTheWay;
    private int openPurchases;
    private int latePurchases;

    // ── reorder ──
    private int orderNow;
    private int orderSoon;
    /** Units sold but still waiting for stock (any date). */
    private int waitingUnits;

    private List<Attention> attention = new ArrayList<>();
    private String granularity;
    private List<SeriesPoint> series = new ArrayList<>();
    private List<ItemPerformance> topItems = new ArrayList<>();
    private List<ItemPerformance> bottomItems = new ArrayList<>();
    private List<AgeBucket> aging = new ArrayList<>();
    private List<SlowItem> slowItems = new ArrayList<>();
    private AbcSummary abc;

    // ── phase 2 ──
    /** Plain-language notes about parts that couldn't be worked out (the rest of the dashboard is still valid). */
    private List<String> warnings = new ArrayList<>();
    private HealthMatrix matrix;
    private Runway runway;
    @OnlyWith(Perm.STOCK_COSTS)
    private List<CostTrend> costTrends = new ArrayList<>();
    private SupplierScorecard suppliers;
    @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
    private MoneyLeaks leaks;
    /** Money tied up in deliveries and how fast it comes back. */
    @OnlyWith(Perm.STOCK_COSTS)
    private PaybackSummary payback;

    @Data
    @NoArgsConstructor
    public static class PaybackSummary {
        /** Deliveries with stock left that haven't paid back yet. */
        private int open;
        /** What those deliveries still have to bring back. */
        private BigDecimal toRecover = BigDecimal.ZERO;
        /** Their unsold units at cost. */
        private BigDecimal onShelf = BigDecimal.ZERO;
        private int wontPayBack;
        private int noSales;
        /** Deliveries that paid back in the period, and their average days from arrival to paid back. */
        private int paidBackInPeriod;
        private Integer avgDaysToPayBack;
        /** Open deliveries, worst first (won't pay back, then no sales, then slowest). */
        private List<PaybackRow> rows = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class PaybackRow {
        private String batchId;
        private Integer batchNumber;
        private String itemId;
        private String itemTitle;
        private String purchaseOrderId;
        private String purchaseOrderCode;
        @OnlyWith(Perm.STOCK_COSTS)
        private PaybackView payback;
    }

    // ── item health matrix: how fast an item sells vs its margin ──
    @Data
    @NoArgsConstructor
    public static class HealthMatrix {
        /** Items need at least this many with sales for the matrix to mean anything. */
        private int minItems;
        /** Split lines: the median sales pace and median margin of the items that sold. */
        private BigDecimal paceSplit;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal marginSplit;
        private List<MatrixPoint> points = new ArrayList<>();
        private int stars;
        private int volume;
        private int niche;
        private int problem;
        /** Items with stock but no sales in the period (not plotted). */
        private int notSelling;
        private List<String> notSellingTitles = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class MatrixPoint {
        private String itemId;
        private String itemTitle;
        private String itemNumber;
        /** Units sold per day in the period. */
        private BigDecimal pace;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        /** Return on everything spent, percent (null = nothing spent). */
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
        private BigDecimal revenue;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit;
        private int units;
        /** STAR (fast, high margin), VOLUME (fast, low margin), NICHE (slow, high margin), PROBLEM (slow, low margin). */
        private String quadrant;
        private String abc;
    }

    // ── stock runway: when each item runs out vs when new stock arrives ──
    @Data
    @NoArgsConstructor
    public static class Runway {
        private LocalDate today;
        private List<RunwayItem> items = new ArrayList<>();
        /** Items that run out before their next delivery arrives (or have no delivery coming). */
        private int gaps;
    }

    @Data
    @NoArgsConstructor
    public static class RunwayItem {
        private String itemId;
        private String itemTitle;
        private String itemNumber;
        private String status;
        private BigDecimal dailyRate;
        private int stock;
        private int backordered;
        /** Days the shelf stock lasts (0 = out now). */
        private int daysLeft;
        private LocalDate runOutDate;
        private Integer incomingQty;
        /** Earliest expected arrival of an open purchase of this item (null = none, or no date given). */
        private LocalDate nextDelivery;
        private boolean deliveryWithoutDate;
        /** Days with no stock between running out and the next delivery (0 = covered). Null = nothing on order. */
        private Integer gapDays;
        private Integer suggestedQty;
        private String abc;
    }

    // ── cost creep: real cost per unit across deliveries ──
    @Data
    @NoArgsConstructor
    public static class CostTrend {
        private String itemId;
        private String itemTitle;
        private String itemNumber;
        private int deliveries;
        private BigDecimal firstCost;
        private BigDecimal previousCost;
        private BigDecimal latestCost;
        /** Latest vs previous delivery, percent. */
        private BigDecimal latestChangePct;
        /** Latest vs first delivery, percent. */
        private BigDecimal totalChangePct;
        /** UP when the latest delivery cost at least 5% more than the one before, DOWN when 5% less. */
        private String direction;
        private List<CostPoint> points = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CostPoint {
        private LocalDate date;
        private int batchNumber;
        private int units;
        private BigDecimal cost;
    }

    // ── supplier scorecard (last 12 months) ──
    @Data
    @NoArgsConstructor
    public static class SupplierScorecard {
        private LocalDate windowFrom;
        private LocalDate windowTo;
        private List<SupplierRow> rows = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class SupplierRow {
        private String supplier;
        private int purchases;
        private int received;
        private int open;
        private int lateNow;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal spend = BigDecimal.ZERO;
        private int unitsOrdered;
        private int unitsArrived;
        private int damaged;
        private int missing;
        /** Damaged (sellable or not) / units that arrived, percent. Null = nothing arrived yet. */
        private BigDecimal damagedPct;
        /** Missing / units ordered on received purchases, percent. */
        private BigDecimal missingPct;
        /** Received on or before the expected date, percent of received purchases that had an expected date. */
        private Integer onTimePct;
        private BigDecimal avgDaysLate;
        /** Average days from order to arrival. */
        private BigDecimal avgLeadDays;
        /** Short plain-language flags, e.g. "Often late". */
        private List<String> flags = new ArrayList<>();
    }

    // ── money leaks in the period ──
    @Data
    @NoArgsConstructor
    public static class MoneyLeaks {
        private BigDecimal total = BigDecimal.ZERO;
        private Leak writtenOff;
        private Leak missing;
        private Leak refunds;
        private Leak losses;
        /** Cancelled orders cost nothing but are worth knowing. */
        private int cancelledOrders;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Leak {
        private int count;
        private int units;
        private BigDecimal amount;
        private String detail;
    }

    @Data
    @NoArgsConstructor
    public static class Kpis {
        private BigDecimal revenue = BigDecimal.ZERO;
        /** Result of the client's profit formula, summed. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit = BigDecimal.ZERO;
        /** Revenue - cost of goods (used for GMROI). */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal grossProfit = BigDecimal.ZERO;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal cogs = BigDecimal.ZERO;
        /** profit / revenue, percent. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        private int orders;
        private int units;
        /** Some cost is still estimated (units waiting for stock). */
        private boolean profitEstimated;
        /** Everything the orders cost (revenue kept - profit): item cost, fees, shipping, extras. */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal roiCost = BigDecimal.ZERO;
        /** Return on investment: profit / roiCost, percent. Null when nothing was spent. */
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Attention {
        /** reorder-now, late-purchases, waiting, losses, slow-stock, claims, reorder-soon */
        private String key;
        /** danger, warn, violet, info */
        private String severity;
        private String title;
        private String detail;
        private int count;
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal amount;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SeriesPoint {
        private LocalDate start;
        private LocalDate end;
        private BigDecimal revenue;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit;
        private int units;
        private int orders;
    }

    @Data
    @NoArgsConstructor
    public static class ItemPerformance {
        private String itemId;
        private String itemTitle;
        private String itemNumber;
        private int units;
        private int orders;
        private BigDecimal revenue = BigDecimal.ZERO;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal cogs = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        /** Everything this item's orders cost (revenue kept - profit). */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal roiCost = BigDecimal.ZERO;
        /** profit / roiCost, percent. Null when nothing was spent. */
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
        private String abc;
        private int stockNow;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AgeBucket {
        private String label;
        private int minDays;
        private Integer maxDays;
        private int units;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal value;
        private int items;
    }

    @Data
    @NoArgsConstructor
    public static class SlowItem {
        private String itemId;
        private String itemTitle;
        private String itemNumber;
        private int units;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal value;
        /** Age of the oldest unit still in stock. */
        private int oldestDays;
        private LocalDate lastSaleDate;
        private String abc;
    }

    @Data
    @NoArgsConstructor
    public static class AbcSummary {
        private LocalDate windowFrom;
        private LocalDate windowTo;
        private int a;
        private int b;
        private int c;
        /** Share of profit made by the A items, percent. */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal aProfitShare;
        private List<String> aItemTitles = new ArrayList<>();
        /** itemId -> A/B/C for badges anywhere in the app. */
        private java.util.Map<String, String> classes = new java.util.LinkedHashMap<>();
    }
}
