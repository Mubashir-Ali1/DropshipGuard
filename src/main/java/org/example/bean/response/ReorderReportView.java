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

/** Reorder suggestions for every item of a client, with totals for the summary tiles. */
@Data
@NoArgsConstructor
public class ReorderReportView {
    private String clientId;
    private String currency;
    /** The client's ROI target, percent (Client.roiTarget, default 25). */
    private int roiTarget = 25;
    private LocalDate today;
    private LocalDateTime generatedAt;
    private ReorderSettingsView settings;

    private int itemCount;
    private int orderNow;
    private int orderSoon;
    private int ok;
    private int notEnoughData;
    private int noSales;
    private int overstocked;
    private int excluded;
    /** Items selling noticeably faster in the last 7 days. */
    private int sellingFaster;
    /** Items to order (now + soon) that have never been bought, so no cost estimate. */
    private int itemsWithoutPrice;
    /** True when the client has no sales at all in the window (explains an empty report). */
    private boolean noSalesInWindow;
    /** Estimated spend for everything to order now or soon, per currency. */
    @OnlyWith(Perm.STOCK_COSTS)
    private List<Money> estimatedSpend = new ArrayList<>();
    private List<ReorderItemView> items = new ArrayList<>();

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Money {
        private String currency;
        private BigDecimal amount;
    }
}
