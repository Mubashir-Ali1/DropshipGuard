package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Every client's stock orders at a glance (GET /order/overview). */
@Data
@NoArgsConstructor
public class OrdersOverviewView {
    private LocalDate from;
    private LocalDate to;
    private long days;
    private LocalDate previousFrom;
    private LocalDate previousTo;
    private LocalDateTime generatedAt;
    private List<ClientRow> clients = new ArrayList<>();
    /** One total per currency, since amounts in different currencies can't be added. */
    private List<CurrencyTotal> totals = new ArrayList<>();
    private int clientsNeedingAttention;
    private int lateOrders;
    private int openReturns;

    @Data
    @NoArgsConstructor
    public static class ClientRow {
        private String clientId;
        private String clientName;
        private String currency;
        /** OK, ATTENTION, NO_ORDERS (none in the period), NEW (never had an order) or FAILED. */
        private String status;
        private int orders;
        private int units;
        private BigDecimal sales = BigDecimal.ZERO;
        private BigDecimal orderEarning = BigDecimal.ZERO;
        private BigDecimal netProfit = BigDecimal.ZERO;
        private BigDecimal previousProfit = BigDecimal.ZERO;
        private BigDecimal margin;
        private BigDecimal returnRate;
        private BigDecimal refunds = BigDecimal.ZERO;
        private int toShip;
        private int late;
        private int openReturns;
        private int lossOrders;
        /** % of the monthly profit goal reached this month; null with no goal. */
        private BigDecimal goalPct;
        private String goalStatus;
        /** The most urgent thing to look at, in words. */
        private String topAlert;
        private int alerts;
        private List<BigDecimal> spark = new ArrayList<>();
    }

    @Data
    @NoArgsConstructor
    public static class CurrencyTotal {
        private String currency;
        private int clients;
        private int orders;
        private BigDecimal orderEarning = BigDecimal.ZERO;
        private BigDecimal netProfit = BigDecimal.ZERO;
        private BigDecimal previousProfit = BigDecimal.ZERO;
    }
}
