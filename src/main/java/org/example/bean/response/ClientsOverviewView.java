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

/** Every client of a user side by side for one period, with a health score each. */
@Data
@NoArgsConstructor
public class ClientsOverviewView {
    private LocalDate from;
    private LocalDate to;
    private long days;
    private LocalDateTime generatedAt;

    private int healthy;
    private int attention;
    private int atRisk;
    private int notStarted;
    /** Clients whose figures couldn't be worked out (the rest are still shown). */
    private int failed;

    /** Sums per currency (amounts in different currencies are never added together). */
    private List<CurrencyTotal> totals = new ArrayList<>();
    private List<ClientHealth> clients = new ArrayList<>();

    @Data
    @NoArgsConstructor
    public static class ClientHealth {
        private String clientId;
        private String clientName;
        private String currency;
        /** OK, NOT_STARTED or FAILED */
        private String status;
        /** Plain-language reason when status is FAILED. */
        private String error;
        private Integer score;
        /** HEALTHY, ATTENTION, AT_RISK or NOT_STARTED */
        private String grade;
        private List<String> reasons = new ArrayList<>();

        private int itemCount;
        /** Has stock items / has dropshipping products or orders (ever, not just in the period). */
        private boolean hasStock;
        private boolean hasDropshipping;
        /** Stock and dropshipping together for the period (orders: cancelled dropshipping orders not counted). */
        private BigDecimal sales;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal margin;
        private BigDecimal salesChangePct;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profitChangePct;
        private int orders;
        /** The split behind the totals. */
        private int stockOrders;
        private BigDecimal stockSales;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal stockProfit;
        private int dropshipOrders;
        private BigDecimal dropshipSales;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal dropshipProfit;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal stockValue;
        private int orderNow;
        private int latePurchases;
        private int waitingUnits;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal slowStockValue;
        @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
        private BigDecimal leaks;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private int profitSharePct;
        /** profit x share when profit is positive. */
        @OnlyWith(Perm.SEE_AGREEMENT)
        private BigDecimal vaShare;
        /** ROI: all costs (eBay fees included), profit ÷ costs, the client's part (profit − your share) ÷ costs, and their target. */
        @OnlyWith(Perm.SEE_COSTS)
        private BigDecimal roiCost;
        /** The client's monthly per-click ads cost for the period (already off the profit and in roiCost). */
        @OnlyWith(Perm.SEE_COSTS)
        private BigDecimal adsCost;
        @OnlyWith({Perm.SEE_COSTS, Perm.SEE_PROFIT})
        private BigDecimal roi;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private BigDecimal clientProfit;
        @OnlyWith({Perm.SEE_AGREEMENT, Perm.SEE_COSTS})
        private BigDecimal clientRoi;
        private int roiTarget = 25;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CurrencyTotal {
        private String currency;
        private int clients;
        private BigDecimal sales;
        @OnlyWith(Perm.SEE_PROFIT)
        private BigDecimal profit;
        @OnlyWith(Perm.STOCK_COSTS)
        private BigDecimal stockValue;
        @OnlyWith(Perm.SEE_AGREEMENT)
        private BigDecimal vaShare;
    }
}
