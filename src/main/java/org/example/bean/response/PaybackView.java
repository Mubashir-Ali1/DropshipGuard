package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * Money tied up in stock and how fast it comes back, for one delivery (batch), one purchase, one item or a client.
 * Amounts are in {@link #currency}. See PaybackCalc for the rules.
 */
@Data
@NoArgsConstructor
public class PaybackView {
    /** PAID_BACK, PAYING_BACK, WONT_PAY_BACK (even if the rest sells at today's average), NO_SALES. */
    private String status;
    private String currency;
    /** What was paid for the stock: units ordered x unit cost + shipping / extra cost. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal invested;
    /** Paid-for units that will never sell: written off as damaged, or missing from the delivery. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal lost;
    /** Sellable units that went into stock. */
    private int units;
    private int soldUnits;
    private int remainingUnits;
    /** Unsold units at their real cost: money still sitting on the shelf. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal onShelf;
    /** Money the sales brought back toward the stock: the cost of the units sold plus their profit. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal recovered;
    /** max(0, invested - recovered). */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal toRecover;
    /** recovered / invested, percent (can pass 100). Null when nothing was invested. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal paybackPct;
    /** Profit made on the units sold so far (the client's formula). */
    @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
    private BigDecimal profit;
    /** Everything those sales cost: item cost, eBay fees, shipping, extras. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal roiCost;
    /** profit / roiCost, percent: ROI on the units sold so far. */
    @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
    private BigDecimal roi;
    /** ROI of the whole delivery if the rest sells like the units so far, lost units included. */
    @OnlyWith({Perm.STOCK_COSTS, Perm.SEE_PROFIT})
    private BigDecimal projectedRoi;
    /** The day the stock went on sale (received date). */
    private LocalDate startDate;
    /** The day the money came back in full. */
    private LocalDate paidBackOn;
    /** startDate to paidBackOn, in days. */
    private Integer daysToPayBack;
    /** Not paid back yet: days from startDate until it would be, at the pace so far. */
    private Integer projectedDaysToPayBack;
    /** WONT_PAY_BACK: what would still be missing after selling everything at today's average. */
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal shortfall;
    /** Some sold units still carry an estimated cost. */
    private boolean estimated;
}
