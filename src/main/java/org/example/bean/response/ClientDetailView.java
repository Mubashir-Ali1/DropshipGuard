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

/**
 * Everything about one client for one period, stock and dropshipping together (the client detail page).
 * Amounts are in the client's currency; stock in other currencies is left out (see {@link #warnings}).
 */
@Data
@NoArgsConstructor
public class ClientDetailView {
    private String clientId;
    private String clientName;
    @OnlyWith(Perm.CLIENT_CONTACT)
    private String email;
    @OnlyWith(Perm.CLIENT_CONTACT)
    private String phone;
    private String country;
    private String city;
    private String currency;
    /** The VA's share of the profit, and the client's (they add up to 100). */
    @OnlyWith(Perm.SEE_AGREEMENT)
    private int vaSharePct;
    @OnlyWith(Perm.SEE_AGREEMENT)
    private int clientSharePct;
    private LocalDateTime clientSince;

    private LocalDate from;
    private LocalDate to;
    private long days;
    private LocalDate previousFrom;
    private LocalDate previousTo;
    /** DAY, WEEK or MONTH: the size of each chart bar. */
    private String granularity;
    private LocalDateTime generatedAt;

    /** The same figures and health score as the client's card on All clients. */
    private ClientsOverviewView.ClientHealth summary;
    private Part stock;
    private Part dropship;
    /** Combined: units sold, average order value, the VA's share, profit per day and the 30-day pace. */
    private int units;
    private BigDecimal avgOrderValue;
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal avgProfitPerOrder;
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal profitPerDay;
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal pace30Days;
    @OnlyWith(Perm.SEE_AGREEMENT)
    private BigDecimal clientShare;

    private List<Point> series = new ArrayList<>();
    private List<AttentionItem> attention = new ArrayList<>();
    private List<Product> topProducts = new ArrayList<>();
    @OnlyWith(Perm.SEE_PROFIT)
    private List<Product> lossProducts = new ArrayList<>();
    private List<RecentOrder> recentOrders = new ArrayList<>();
    private StockSide stockSide;
    private DropshipSide dropshipSide;
    private Insights insights = new Insights();
    /** The client's return on their money: period figures, money still in stock and the 12-month trend. */
    @OnlyWith({Perm.SEE_COSTS, Perm.SEE_PROFIT})
    private ClientRoi roi;
    private List<String> warnings = new ArrayList<>();

    /** One kind of business in the period. */
    @Data
    @NoArgsConstructor
    public static class Part {
        private boolean active;
        private int orders;
        private int units;
        private BigDecimal sales = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        private BigDecimal previousSales = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal previousProfit = BigDecimal.ZERO;
        private BigDecimal salesChangePct;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitChangePct;
        @OnlyWith(Perm.SEE_PROFIT)
        private int lossOrders;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal lossAmount = BigDecimal.ZERO;
        private int refunded;
        private int cancelled;
        /** Some stock costs are estimates (units sold before the stock arrived). */
        private boolean profitEstimated;
        /** Share of the combined profit / sales, percent (null when the total is 0 or negative). */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitSharePct;
        private BigDecimal salesSharePct;
        /** All costs the profit formula counted (eBay fees included), and profit ÷ those costs in percent. */
        @OnlyWith(Perm.SEE_COSTS)
        private BigDecimal roiCost = BigDecimal.ZERO;
        @OnlyWith({Perm.SEE_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
    }

    /**
     * The client pays for the stock and the supplier orders, so all the costs are the client's money in. The VA
     * takes their share of a profit; a loss stays with the client. Percents have one decimal, null when nothing was spent.
     */
    @Data
    @NoArgsConstructor
    public static class ClientRoi {
        private int target;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private int vaSharePct;
        /** The period: all costs, the profit, ROI on it, the VA's share, what the client keeps and their ROI. */
        @OnlyWith(Perm.SEE_COSTS)
        private BigDecimal moneyIn = BigDecimal.ZERO;
        /** The client's monthly per-click ads cost for the period (already in moneyIn and off the profit). */
        @OnlyWith(Perm.SEE_COSTS)
        private BigDecimal adsCost = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit = BigDecimal.ZERO;
        @OnlyWith({Perm.SEE_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private BigDecimal vaShare = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private BigDecimal clientProfit = BigDecimal.ZERO;
        @OnlyWith({Perm.SEE_AGREEMENT, Perm.SEE_COSTS})
        private BigDecimal clientRoi;
        /** The same for the period before, to compare. */
        @OnlyWith({Perm.SEE_AGREEMENT, Perm.SEE_COSTS})
        private BigDecimal previousClientRoi;
        /** Client ROI change in points (null when either side has no costs). */
        @OnlyWith({Perm.SEE_AGREEMENT, Perm.SEE_COSTS})
        private BigDecimal clientRoiChange;
        /** Some stock costs are estimates (sold before the stock arrived). */
        private boolean estimated;

        /** Stock money still out today, not the period. */
        private boolean hasStock;
        /** What the client's deliveries still have to bring back, the unsold units at cost, and how many deliveries. */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal stockToRecover = BigDecimal.ZERO;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal stockOnShelf = BigDecimal.ZERO;
        private int openDeliveries;
        /** Deliveries that won't pay back at today's prices, and about how much won't come back. */
        private int wontPayBack;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal shortfall = BigDecimal.ZERO;
        /** Deliveries with nothing sold yet. */
        private int noSales;
        /** Paid for, not arrived yet. */
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal onTheWay = BigDecimal.ZERO;
        /** Deliveries paid back in the period and their average days. */
        private int paidBackInPeriod;
        private Integer avgDaysToPayBack;

        /** Month by month, oldest first, ending with the period's last month (12 months, empty ones included). */
        private List<RoiMonth> months = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class RoiMonth {
        /** First day of the month. */
        private LocalDate month;
        private int orders;
        @OnlyWith(Perm.SEE_COSTS)
        private BigDecimal cost = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private BigDecimal clientProfit = BigDecimal.ZERO;
        @OnlyWith({Perm.SEE_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
        @OnlyWith({Perm.SEE_AGREEMENT, Perm.SEE_COSTS})
        private BigDecimal clientRoi;
        /** The month isn't over yet (it ends after the period). */
        private boolean partial;
        private boolean estimated;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Point {
        private LocalDate start;
        private LocalDate end;
        private BigDecimal stockSales;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal stockProfit;
        private int stockOrders;
        private BigDecimal dropshipSales;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal dropshipProfit;
        private int dropshipOrders;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AttentionItem {
        private String key;
        /** stock or dropship */
        private String kind;
        /** danger, warn, violet, info */
        private String severity;
        private String title;
        private String detail;
        private int count;
        @OnlyWith({Perm.SEE_COSTS, Perm.SEE_PROFIT})
        private BigDecimal amount;
        /** Page that fixes it, and its tab (may be null). */
        private String route;
        private String tab;
    }

    @Data
    @NoArgsConstructor
    public static class Product {
        private String kind;
        private String id;
        private String title;
        private String itemNumber;
        private int orders;
        private int units;
        private BigDecimal sales = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit = BigDecimal.ZERO;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        /** Share of the client's total profit, percent (only for profitable products when total profit is positive). */
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitSharePct;
    }

    @Data
    @NoArgsConstructor
    public static class RecentOrder {
        private String kind;
        private String id;
        private LocalDate date;
        private String orderNumber;
        private String title;
        private int quantity;
        private BigDecimal sale;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit;
        private String status;
        /** good, warn, info, violet, danger, muted */
        private String tone;
        private boolean estimated;
    }

    @Data
    @NoArgsConstructor
    public static class StockSide {
        private int items;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal stockValue;
        private int stockUnits;
        private int orderNow;
        private int orderSoon;
        private int openPurchases;
        private int latePurchases;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal cashOnTheWay;
        private int unitsOnTheWay;
        private int waitingUnits;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal slowStockValue;
        private Integer sellThrough;
        private Integer daysOfInventory;
    }

    @Data
    @NoArgsConstructor
    public static class DropshipSide {
        private int products;
        private int productsWithoutCost;
        private int productsWithoutLink;
        /** Orders not sent yet (Pending / Ordered), any date, and how old the oldest is. */
        private int openOrders;
        private Integer oldestOpenDays;
        private boolean customFormula;
        private List<StatusCount> statuses = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StatusCount {
        private String status;
        private int count;
    }

    @Data
    @NoArgsConstructor
    public static class Insights {
        private LocalDate bestDay;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal bestDayProfit;
        private int bestDayOrders;
        /** MONDAY ... SUNDAY with the most orders (null with fewer than 5 orders). */
        private String busiestWeekday;
        private int busiestWeekdayOrders;
        private String topProduct;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal topProductSharePct;
        private int activeDays;
        private LocalDate lastOrderDate;
        private Integer daysSinceLastOrder;
    }
}
