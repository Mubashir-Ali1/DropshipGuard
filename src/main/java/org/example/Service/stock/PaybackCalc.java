package org.example.Service.stock;

import org.example.Service.dashboard.OrdersDashboardCalc;
import org.example.bean.response.PaybackView;
import org.example.entity.BatchAllocation;
import org.example.entity.SalesOrder;
import org.example.entity.StockBatch;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Pure maths for "money tied up in stock": no database, so every rule is unit-tested.
 *
 * <ul>
 *   <li><b>Invested</b> = units ordered x unit cost + the delivery's shipping / extra cost (what was paid).
 *       Damaged-and-written-off and missing units are part of it and also counted as <b>lost</b>.</li>
 *   <li>Each sale takes units from batches (FIFO). Its share of a batch = the cost of the units it kept from
 *       that batch / its whole item cost (by units when the cost is zero). Units put back by a return don't count.</li>
 *   <li><b>Recovered</b> = share x (profit + item cost): the money the sale brought back toward the stock.</li>
 *   <li><b>Paid back</b> on the day recovered reaches invested. Until then the pace so far gives an estimate, and if
 *       even selling the rest at today's average can't reach it, the delivery <b>won't pay back</b>.</li>
 *   <li><b>ROI so far</b> = profit / everything the sales cost (same as on the orders pages);
 *       <b>projected ROI</b> assumes the rest sells the same way and counts the lost units.</li>
 * </ul>
 * Cancelled and refunded (cancelled-after-sale) orders gave their units back, so they are left out.
 */
public final class PaybackCalc {

    public static final String PAID_BACK = "PAID_BACK";
    public static final String PAYING_BACK = "PAYING_BACK";
    public static final String WONT_PAY_BACK = "WONT_PAY_BACK";
    public static final String NO_SALES = "NO_SALES";

    private PaybackCalc() {
    }

    /** One sale's part of a batch. */
    public record Share(LocalDate date, int units, BigDecimal recovered, BigDecimal profit, BigDecimal roiCost, boolean estimated) {
    }

    /** One delivery inside a total: projections are made per delivery, so one item never stands in for another. */
    private record Part(BigDecimal invested, BigDecimal lost, int remaining, int sold, BigDecimal recovered,
                        BigDecimal profit, BigDecimal roiCost) {
        static Part of(BigDecimal invested, BigDecimal lost, int remaining, List<Share> shares) {
            BigDecimal rec = BigDecimal.ZERO, profit = BigDecimal.ZERO, cost = BigDecimal.ZERO;
            int sold = 0;
            for (Share s : shares) {
                rec = rec.add(s.recovered());
                profit = profit.add(s.profit());
                cost = cost.add(s.roiCost());
                sold += s.units();
            }
            return new Part(invested, lost, remaining, sold, rec, profit, cost);
        }
    }

    /** Running totals for a batch, a purchase, an item or a client (one currency). */
    public static final class Acc {
        private final String currency;
        private BigDecimal invested = BigDecimal.ZERO;
        private BigDecimal lost = BigDecimal.ZERO;
        private BigDecimal onShelf = BigDecimal.ZERO;
        private int units;
        private int remaining;
        private LocalDate start;
        private final List<Share> shares = new ArrayList<>();
        private final List<Part> parts = new ArrayList<>();

        public Acc(String currency) {
            this.currency = currency;
        }

        /** A received batch and the sales that took units from it. */
        public Acc addBatch(StockBatch b, Collection<SalesOrder> orders) {
            BigDecimal unit = nz(b.getItemCost());
            int purchased = nz(b.getQtyPurchased());
            int paidUnits = paidUnits(b);
            BigDecimal paid = unit.multiply(BigDecimal.valueOf(paidUnits)).add(nz(b.getExtraCost()));
            BigDecimal gone = unit.multiply(BigDecimal.valueOf(Math.max(0, paidUnits - purchased)));
            invested = invested.add(paid);
            lost = lost.add(gone);
            units += purchased;
            int left = Math.max(0, nz(b.getQtyRemaining()));
            remaining += left;
            onShelf = onShelf.add(b.landedUnitCost().multiply(BigDecimal.valueOf(left)));
            start = earliest(start, b.getPurchaseDate());
            List<Share> mine = shares(b, orders);
            shares.addAll(mine);
            parts.add(Part.of(paid, gone, left, mine));
            return this;
        }

        /** A purchase line where nothing sellable arrived: all of it was paid for and lost. */
        public Acc addLost(BigDecimal amount, LocalDate date) {
            invested = invested.add(nz(amount));
            lost = lost.add(nz(amount));
            start = earliest(start, date);
            parts.add(Part.of(nz(amount), nz(amount), 0, List.of()));
            return this;
        }

        public Acc add(Acc other) {
            invested = invested.add(other.invested);
            lost = lost.add(other.lost);
            onShelf = onShelf.add(other.onShelf);
            units += other.units;
            remaining += other.remaining;
            start = earliest(start, other.start);
            shares.addAll(other.shares);
            parts.addAll(other.parts);
            return this;
        }

        public boolean isEmpty() {
            return invested.signum() == 0 && units == 0 && shares.isEmpty();
        }

        public String currency() {
            return currency;
        }
    }

    /** Units paid for: the ordered quantity for a purchase batch (as on the purchase total), else what arrived. */
    static int paidUnits(StockBatch b) {
        return b.getQtyOrdered() != null ? b.getQtyOrdered() : nz(b.getQtyPurchased()) + nz(b.getQtyDamaged());
    }

    /** Each sale's part of one batch. */
    public static List<Share> shares(StockBatch b, Collection<SalesOrder> orders) {
        List<Share> out = new ArrayList<>();
        if (orders == null) {
            return out;
        }
        for (SalesOrder o : orders) {
            if (!o.isActive() || o.isStockReleased() || o.getAllocations() == null || o.getOrderDate() == null) {
                continue;
            }
            int allocated = 0;
            BigDecimal unitCost = BigDecimal.ZERO;
            for (BatchAllocation a : o.getAllocations()) {
                if (Objects.equals(a.getBatchId(), b.getId())) {
                    allocated += nz(a.getQty());
                    unitCost = nz(a.getUnitCost());
                }
            }
            if (allocated <= 0) {
                continue;
            }
            int kept = Math.max(0, allocated - restocked(o, b.getId()));
            BigDecimal cogs = nz(o.getCostOfGoods());
            BigDecimal weight;
            if (cogs.signum() > 0) {
                weight = unitCost.multiply(BigDecimal.valueOf(kept)).divide(cogs, 10, RoundingMode.HALF_UP);
            } else {
                int qty = nz(o.getQuantity());
                weight = qty > 0 ? BigDecimal.valueOf(allocated).divide(BigDecimal.valueOf(qty), 10, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            }
            if (weight.signum() == 0 && kept == 0) {
                continue;
            }
            BigDecimal profit = OrdersDashboardCalc.profit(o);
            out.add(new Share(o.getOrderDate().toLocalDate(), kept,
                    weight.multiply(profit.add(cogs)), weight.multiply(profit),
                    weight.multiply(OrdersDashboardCalc.roiCost(o)), o.isProfitEstimated()));
        }
        return out;
    }

    private static int restocked(SalesOrder o, String batchId) {
        if (o.getRefund() == null || o.getRefund().getRestocked() == null) {
            return 0;
        }
        return o.getRefund().getRestocked().stream()
                .filter(r -> Objects.equals(r.getBatchId(), batchId)).mapToInt(r -> nz(r.getQty())).sum();
    }

    public static PaybackView finish(Acc a, LocalDate today) {
        PaybackView v = new PaybackView();
        v.setCurrency(a.currency);
        BigDecimal invested = a.invested;
        BigDecimal recovered = BigDecimal.ZERO, profit = BigDecimal.ZERO, roiCost = BigDecimal.ZERO;
        int sold = 0;
        boolean estimated = false;
        List<Share> byDate = new ArrayList<>(a.shares);
        byDate.sort(Comparator.comparing(Share::date));
        LocalDate paidBackOn = null;
        for (Share s : byDate) {
            recovered = recovered.add(s.recovered());
            profit = profit.add(s.profit());
            roiCost = roiCost.add(s.roiCost());
            sold += s.units();
            estimated |= s.estimated();
            if (paidBackOn == null && invested.signum() > 0 && recovered.compareTo(invested) >= 0) {
                paidBackOn = s.date();
            }
        }
        v.setInvested(money(invested));
        v.setLost(money(a.lost));
        v.setUnits(a.units);
        v.setSoldUnits(sold);
        v.setRemainingUnits(a.remaining);
        v.setOnShelf(money(a.onShelf));
        v.setRecovered(money(recovered));
        v.setToRecover(money(invested.subtract(recovered).max(BigDecimal.ZERO)));
        v.setPaybackPct(pct(recovered, invested));
        v.setProfit(money(profit));
        v.setRoiCost(money(roiCost));
        v.setRoi(pct(profit, roiCost));
        v.setStartDate(a.start);
        v.setEstimated(estimated);

        // Each delivery is projected on its own sales: if the rest sells like its units so far.
        BigDecimal reachable = BigDecimal.ZERO, projProfit = BigDecimal.ZERO, projCost = BigDecimal.ZERO;
        boolean projectable = false, unknown = false;
        for (Part p : a.parts) {
            if (p.sold() > 0) {
                BigDecimal n = BigDecimal.valueOf(p.sold());
                BigDecimal all = BigDecimal.valueOf(p.sold() + (long) p.remaining());
                reachable = reachable.add(p.recovered()).add(p.recovered().divide(n, 10, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(p.remaining())));
                projProfit = projProfit.add(p.profit().divide(n, 10, RoundingMode.HALF_UP).multiply(all)).subtract(p.lost());
                projCost = projCost.add(p.roiCost().divide(n, 10, RoundingMode.HALF_UP).multiply(all)).add(p.lost());
                projectable = true;
            } else if (p.remaining() > 0) {
                // Nothing sold from it yet: no evidence either way, so assume it brings back what it cost (not the lost units).
                reachable = reachable.add(p.recovered()).add(p.invested().subtract(p.lost()));
                unknown = true;
            } else {
                // Nothing left to sell (all lost): nothing more comes back.
                reachable = reachable.add(p.recovered());
                projProfit = projProfit.subtract(p.lost());
                projCost = projCost.add(p.lost());
            }
        }
        if (projectable && !unknown) {
            v.setProjectedRoi(pct(projProfit, projCost));
        }

        if (paidBackOn != null) {
            v.setStatus(PAID_BACK);
            v.setPaidBackOn(paidBackOn);
            v.setDaysToPayBack(a.start == null ? null : (int) Math.max(0, ChronoUnit.DAYS.between(a.start, paidBackOn)));
        } else if (invested.signum() <= 0) {
            v.setStatus(sold > 0 ? PAID_BACK : NO_SALES); // nothing to pay back
        } else if (sold == 0) {
            v.setStatus(NO_SALES);
        } else {
            if (reachable.compareTo(invested) < 0) {
                v.setStatus(WONT_PAY_BACK);
                v.setShortfall(money(invested.subtract(reachable)));
            } else {
                v.setStatus(PAYING_BACK);
                if (a.start != null && recovered.signum() > 0) {
                    long soFar = Math.max(1, ChronoUnit.DAYS.between(a.start, today));
                    BigDecimal perDay = recovered.divide(BigDecimal.valueOf(soFar), 10, RoundingMode.HALF_UP);
                    long more = invested.subtract(recovered).divide(perDay, 0, RoundingMode.CEILING).longValue();
                    v.setProjectedDaysToPayBack((int) Math.min(9999, soFar + more));
                }
            }
        }
        return v;
    }

    // ================================================================ helpers

    private static LocalDate earliest(LocalDate a, LocalDate b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isBefore(b) ? a : b;
    }

    static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        if (whole == null || whole.signum() <= 0 || part == null) {
            return null;
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
