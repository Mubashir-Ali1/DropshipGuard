package org.example.Service.dashboard;

import org.example.Util.StringUtils;
import org.example.bean.response.OrdersDashboardView;
import org.example.bean.response.OrdersDashboardView.Attention;
import org.example.bean.response.OrdersDashboardView.ItemRow;
import org.example.bean.response.OrdersDashboardView.Kpis;
import org.example.bean.response.OrdersDashboardView.SeriesPoint;
import org.example.bean.response.OrdersDashboardView.ShipRow;
import org.example.entity.OrderRefund;
import org.example.entity.OrderStatusChange;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure maths for the stock orders dashboard: no database, so every rule is unit-tested.
 *
 * Per order (same as the Stock orders page):
 *   order earning = sale - marketplace fees - ad fees - shipping label - refund - return label + fee credit
 *   profit        = the client's formula result (falls back to order earning - item cost)
 * Cancelled orders only count as "cancelled", plus the loss kept on them (a label not voided, fees not credited),
 * which comes off the profit and counts as a cost for ROI.
 */
public final class OrdersDashboardCalc {

    /** An order not shipped after this many days is late (eBay expects 1-3 business days handling). */
    public static final int LATE_AFTER_DAYS = 2;
    /** A return open this long needs a nudge. */
    public static final int RETURN_STALE_DAYS = 7;
    /** Fee rate rising by this many points is flagged. */
    public static final BigDecimal FEE_RISE_POINTS = BigDecimal.ONE;
    public static final int TOP_ITEMS = 5;
    static final int SHIP_ROWS = 6;

    private OrdersDashboardCalc() {
    }

    // ================================================================ per order

    public static boolean counted(SalesOrder o) {
        return o.getStatus() != null && o.getStatus() != OrderStatus.CANCELLED;
    }

    public static BigDecimal earning(SalesOrder o) {
        if (o.getStatus() == OrderStatus.CANCELLED) {
            return BigDecimal.ZERO;
        }
        OrderRefund r = o.getRefund();
        BigDecimal v = nz(o.getSalePrice()).subtract(nz(o.getEbayFees())).subtract(nz(o.getAdFees())).subtract(nz(o.getShippingCost()));
        if (r != null) {
            v = v.subtract(nz(r.getAmount())).subtract(nz(r.getReturnShippingCost())).add(nz(r.getEbayFeeCredit()));
        }
        return v;
    }

    /** What a cancelled order still cost (kept in the order or the extension), 0 for other orders. */
    public static BigDecimal cancelledLoss(SalesOrder o) {
        return o.getStatus() == OrderStatus.CANCELLED ? nz(o.getCancelledLoss()).max(BigDecimal.ZERO) : BigDecimal.ZERO;
    }

    /** The order's VAT on the sale kept (lowered by a refund). */
    public static BigDecimal vat(SalesOrder o) {
        return counted(o) ? org.example.Service.profit.ProfitCalculator.vatKept(o, o.netRevenue()) : BigDecimal.ZERO;
    }

    /** The formula's profit; a cancelled order's is minus its kept loss. */
    public static BigDecimal profit(SalesOrder o) {
        if (o.getStatus() == OrderStatus.CANCELLED) {
            return cancelledLoss(o).negate();
        }
        return o.getNetProfit() != null ? o.getNetProfit() : earning(o).subtract(nz(o.getCostOfGoods()));
    }

    /**
     * Everything an order cost, for ROI: what the seller kept from the buyer minus the profit.
     * That is item cost + eBay fees + shipping + return label + other charges + formula extras.
     */
    public static BigDecimal roiCost(SalesOrder o) {
        if (!counted(o)) {
            return cancelledLoss(o);
        }
        return o.netRevenue().subtract(profit(o)).max(BigDecimal.ZERO);
    }

    /** True once the order left: it is shipped / delivered / returned now, or its history says it shipped. */
    public static boolean shipped(SalesOrder o) {
        if (o.getStatus() != null && o.getStatus().hasShipped()) {
            return true;
        }
        if (o.getRefund() != null && o.getRefund().isItemReturned()) {
            return true;
        }
        if (o.getStatusHistory() != null) {
            for (OrderStatusChange h : o.getStatusHistory()) {
                if (h.getStatus() != null && h.getStatus().hasShipped()) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean returned(SalesOrder o) {
        return o.getStatus() == OrderStatus.RETURN_REQUESTED || (o.getRefund() != null && o.getRefund().isItemReturned());
    }

    public static boolean in(SalesOrder o, LocalDate from, LocalDate to) {
        if (o.getOrderDate() == null) {
            return false;
        }
        LocalDate d = o.getOrderDate().toLocalDate();
        return !d.isBefore(from) && !d.isAfter(to);
    }

    public static boolean sameCurrency(SalesOrder o, String currency) {
        return StringUtils.isNullOrEmpty(o.getCurrencyType()) || o.getCurrencyType().equalsIgnoreCase(currency);
    }

    // ================================================================ KPIs

    public static Kpis kpis(List<SalesOrder> orders) {
        Kpis k = new Kpis();
        BigDecimal grossFees = BigDecimal.ZERO;
        for (SalesOrder o : orders) {
            if (!counted(o)) {
                k.setCancelled(k.getCancelled() + 1);
                BigDecimal loss = cancelledLoss(o);
                k.setCancelledLoss(k.getCancelledLoss().add(loss));
                k.setNetProfit(k.getNetProfit().subtract(loss));
                k.setRoiCost(k.getRoiCost().add(loss));
                continue;
            }
            OrderRefund r = o.getRefund();
            k.setOrders(k.getOrders() + 1);
            k.setUnits(k.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            k.setSales(k.getSales().add(nz(o.getSalePrice())));
            grossFees = grossFees.add(nz(o.getEbayFees()));
            BigDecimal fees = nz(o.getEbayFees()).subtract(r == null ? BigDecimal.ZERO : nz(r.getEbayFeeCredit()));
            k.setEbayFees(k.getEbayFees().add(fees));
            k.setAdFees(k.getAdFees().add(nz(o.getAdFees())));
            k.setVat(k.getVat().add(vat(o)));
            k.setShipping(k.getShipping().add(nz(o.getShippingCost())).add(r == null ? BigDecimal.ZERO : nz(r.getReturnShippingCost())));
            if (r != null) {
                k.setRefunds(k.getRefunds().add(nz(r.getAmount())));
                k.setRefundedOrders(k.getRefundedOrders() + 1);
            }
            k.setOrderEarning(k.getOrderEarning().add(earning(o)));
            k.setItemCost(k.getItemCost().add(nz(o.getCostOfGoods())));
            k.setOtherCosts(k.getOtherCosts().add(nz(o.getOtherCosts())));
            k.setNetProfit(k.getNetProfit().add(profit(o)));
            k.setRoiCost(k.getRoiCost().add(roiCost(o)));
            if (shipped(o)) {
                k.setShippedOrders(k.getShippedOrders() + 1);
            }
            if (returned(o)) {
                k.setReturnedOrders(k.getReturnedOrders() + 1);
            }
            if (o.isProfitEstimated()) {
                k.setProfitEstimated(true);
            }
        }
        k.setSales(money(k.getSales()));
        k.setRefunds(money(k.getRefunds()));
        k.setEbayFees(money(k.getEbayFees()));
        k.setAdFees(money(k.getAdFees()));
        k.setVat(money(k.getVat()));
        k.setCancelledLoss(money(k.getCancelledLoss()));
        k.setShipping(money(k.getShipping()));
        k.setOrderEarning(money(k.getOrderEarning()));
        k.setItemCost(money(k.getItemCost()));
        k.setNetProfit(money(k.getNetProfit()));
        k.setOtherCosts(money(k.getOtherCosts()));
        k.setRoiCost(money(k.getRoiCost()));
        k.setRoi(pct(k.getNetProfit(), k.getRoiCost()));
        k.setFormulaAdjustment(money(k.getNetProfit().subtract(k.getOrderEarning().subtract(k.getItemCost()).subtract(k.getOtherCosts())
                .subtract(k.getVat()).subtract(k.getCancelledLoss()))));
        k.setMargin(pct(k.getNetProfit(), k.getSales().subtract(k.getRefunds())));
        k.setFeeRate(pct(grossFees, k.getSales()));
        if (k.getOrders() > 0) {
            BigDecimal n = BigDecimal.valueOf(k.getOrders());
            k.setAvgOrderValue(k.getOrderEarning().divide(n, 2, RoundingMode.HALF_UP));
            k.setProfitPerOrder(k.getNetProfit().divide(n, 2, RoundingMode.HALF_UP));
        }
        k.setReturnRate(k.getShippedOrders() == 0 ? null
                : BigDecimal.valueOf(k.getReturnedOrders() * 100.0 / k.getShippedOrders()).setScale(1, RoundingMode.HALF_UP));
        return k;
    }

    // ================================================================ chart

    public static List<SeriesPoint> series(List<SalesOrder> current, LocalDate from, LocalDate to, DashboardMath.Granularity g) {
        List<SeriesPoint> out = new ArrayList<>();
        for (DashboardMath.Bucket b : DashboardMath.buckets(from, to, g)) {
            List<SalesOrder> in = current.stream()
                    .filter(o -> o.getOrderDate() != null && b.contains(o.getOrderDate().toLocalDate())).toList();
            Kpis k = kpis(in);
            out.add(new SeriesPoint(b.start(), b.end(), k.getOrders(), k.getUnits(), k.getSales(), k.getOrderEarning(),
                    k.getNetProfit(), k.getRefunds()));
        }
        return out;
    }

    public static OrdersDashboardView.Waterfall waterfall(Kpis k) {
        OrdersDashboardView.Waterfall w = new OrdersDashboardView.Waterfall();
        w.setSales(k.getSales());
        w.setEbayFees(k.getEbayFees());
        w.setAdFees(k.getAdFees());
        w.setVat(k.getVat());
        w.setCancelledLoss(k.getCancelledLoss());
        w.setShipping(k.getShipping());
        w.setRefunds(k.getRefunds());
        w.setItemCost(k.getItemCost());
        w.setOtherCosts(k.getOtherCosts());
        // Positive = the formula takes money away from "earning - cost".
        w.setFormulaAdjustment(k.getFormulaAdjustment().negate());
        w.setNetProfit(k.getNetProfit());
        return w;
    }

    // ================================================================ items

    /** Per item, sorted by profit (best first). */
    public static List<ItemRow> items(List<SalesOrder> current) {
        Map<String, ItemRow> rows = new LinkedHashMap<>();
        Map<String, BigDecimal[]> costs = new LinkedHashMap<>(); // fees, shipping, itemCost, refunds
        for (SalesOrder o : current) {
            if (!counted(o) || o.getItemId() == null) {
                continue;
            }
            ItemRow r = rows.computeIfAbsent(o.getItemId(), id -> {
                ItemRow n = new ItemRow();
                n.setItemId(id);
                n.setItemTitle(o.getItemTitle());
                n.setItemNumber(o.getItemNumber());
                return n;
            });
            BigDecimal[] c = costs.computeIfAbsent(o.getItemId(), id -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            OrderRefund ref = o.getRefund();
            r.setOrders(r.getOrders() + 1);
            r.setUnits(r.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            r.setSales(r.getSales().add(nz(o.getSalePrice())));
            r.setOrderEarning(r.getOrderEarning().add(earning(o)));
            r.setNetProfit(r.getNetProfit().add(profit(o)));
            r.setRoiCost(r.getRoiCost().add(roiCost(o)));
            if (ref != null) {
                r.setRefunds(r.getRefunds() + 1);
            }
            c[0] = c[0].add(nz(o.getEbayFees()).subtract(ref == null ? BigDecimal.ZERO : nz(ref.getEbayFeeCredit())));
            c[1] = c[1].add(nz(o.getShippingCost())).add(ref == null ? BigDecimal.ZERO : nz(ref.getReturnShippingCost()));
            c[2] = c[2].add(nz(o.getCostOfGoods()));
            c[3] = c[3].add(ref == null ? BigDecimal.ZERO : nz(ref.getAmount()));
        }
        for (ItemRow r : rows.values()) {
            BigDecimal[] c = costs.get(r.getItemId());
            BigDecimal kept = r.getSales().subtract(c[3]);
            r.setSales(money(r.getSales()));
            r.setOrderEarning(money(r.getOrderEarning()));
            r.setNetProfit(money(r.getNetProfit()));
            r.setMargin(pct(r.getNetProfit(), kept));
            r.setRoiCost(money(r.getRoiCost()));
            r.setRoi(pct(r.getNetProfit(), r.getRoiCost()));
            r.setProfitPerUnit(r.getUnits() > 0 ? r.getNetProfit().divide(BigDecimal.valueOf(r.getUnits()), 2, RoundingMode.HALF_UP) : null);
            if (r.getNetProfit().signum() < 0) {
                r.setCause(cause(r.getSales(), c));
            }
        }
        List<ItemRow> list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparing(ItemRow::getNetProfit).reversed().thenComparing(ItemRow::getItemTitle, Comparator.nullsLast(String::compareTo)));
        return list;
    }

    /** The biggest cost, in words: "Shipping takes 45% of the sale". */
    static String cause(BigDecimal sales, BigDecimal[] c) {
        String[] names = {"Marketplace fees", "Shipping", "Item cost", "Refunds"};
        int top = 0;
        for (int i = 1; i < c.length; i++) {
            if (c[i].compareTo(c[top]) > 0) {
                top = i;
            }
        }
        if (sales.signum() <= 0) {
            return names[top] + " with no sale price";
        }
        BigDecimal share = c[top].multiply(BigDecimal.valueOf(100)).divide(sales, 0, RoundingMode.HALF_UP);
        String[] verbs = {" take ", " takes ", " takes ", " gave back "};
        return names[top] + verbs[top] + share.toPlainString() + "% of the sale";
    }

    public static List<ItemRow> top(List<ItemRow> items) {
        return items.stream().filter(r -> r.getNetProfit().signum() > 0).limit(TOP_ITEMS).toList();
    }

    /** Items that made money but less ROI than the target (losses are listed on their own), lowest ROI first. */
    public static List<ItemRow> belowRoiTarget(List<ItemRow> items, int target) {
        BigDecimal t = BigDecimal.valueOf(target);
        return items.stream()
                .filter(r -> r.getNetProfit().signum() >= 0 && r.getRoi() != null && r.getRoi().compareTo(t) < 0)
                .sorted(Comparator.comparing(ItemRow::getRoi).thenComparing(ItemRow::getItemTitle, Comparator.nullsLast(String::compareTo)))
                .toList();
    }

    public static List<ItemRow> losses(List<ItemRow> items) {
        return items.stream().filter(r -> r.getNetProfit().signum() < 0)
                .sorted(Comparator.comparing(ItemRow::getNetProfit)).limit(TOP_ITEMS).toList();
    }

    // ================================================================ to ship (right now, any date)

    public static OrdersDashboardView.ToShip toShip(List<SalesOrder> all, LocalDate today) {
        OrdersDashboardView.ToShip t = new OrdersDashboardView.ToShip();
        List<SalesOrder> open = all.stream()
                .filter(o -> o.getStatus() == OrderStatus.PENDING || o.getStatus() == OrderStatus.ORDERED_FROM_SUPPLIER)
                .filter(o -> o.getOrderDate() != null)
                .sorted(Comparator.comparing(SalesOrder::getOrderDate))
                .toList();
        t.setCount(open.size());
        for (SalesOrder o : open) {
            long age = Math.max(0, ChronoUnit.DAYS.between(o.getOrderDate().toLocalDate(), today));
            t.setUnits(t.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            if (age >= LATE_AFTER_DAYS) {
                t.setLate(t.getLate() + 1);
            }
            if (t.getOldestAgeDays() == null) {
                t.setOldestAgeDays((int) age);
            }
            if (t.getOrders().size() < SHIP_ROWS) {
                t.getOrders().add(new ShipRow(o.getId(), o.getEbayOrderNumber(), o.getBuyerName(), o.getItemTitle(),
                        o.getQuantity() == null ? 0 : o.getQuantity(), o.getStatus().name(), o.getOrderDate(), age,
                        o.getShortageQty() == null ? 0 : o.getShortageQty()));
            }
        }
        return t;
    }

    // ================================================================ best day

    public static OrdersDashboardView.BestDay bestDay(List<SalesOrder> current, long days) {
        if (days < 3) {
            return null; // "best day" of a 1-2 day period isn't news
        }
        Map<LocalDate, BigDecimal> profit = new LinkedHashMap<>();
        Map<LocalDate, Integer> count = new LinkedHashMap<>();
        for (SalesOrder o : current) {
            if (!counted(o) || o.getOrderDate() == null) {
                continue;
            }
            LocalDate d = o.getOrderDate().toLocalDate();
            profit.merge(d, profit(o), BigDecimal::add);
            count.merge(d, 1, Integer::sum);
        }
        return profit.entrySet().stream()
                .filter(e -> e.getValue().signum() > 0)
                .max(Map.Entry.<LocalDate, BigDecimal>comparingByValue().thenComparing(Map.Entry::getKey))
                .map(e -> new OrdersDashboardView.BestDay(e.getKey(), money(e.getValue()), count.get(e.getKey())))
                .orElse(null);
    }

    // ================================================================ needs attention

    public static List<Attention> attention(List<SalesOrder> all, List<SalesOrder> current, Kpis now, Kpis before,
                                            OrdersDashboardView.ToShip toShip, List<ItemRow> lossItems,
                                            OrdersDashboardView.BestDay best, LocalDate today, String currency) {
        List<Attention> list = new ArrayList<>();

        if (toShip.getLate() > 0) {
            list.add(new Attention("late-shipping", "danger",
                    toShip.getLate() + " order(s) not shipped for " + LATE_AFTER_DAYS + "+ days",
                    "Oldest is " + toShip.getOldestAgeDays() + " day(s) old. Late shipping hurts your seller rating.",
                    toShip.getLate(), null, "PENDING"));
        }

        List<SalesOrder> returns = all.stream().filter(o -> o.getStatus() == OrderStatus.RETURN_REQUESTED).toList();
        if (!returns.isEmpty()) {
            long oldest = returns.stream()
                    .map(o -> o.getReturnRequestedAt() != null ? o.getReturnRequestedAt() : o.getUpdatedDate())
                    .filter(java.util.Objects::nonNull)
                    .mapToLong(d -> ChronoUnit.DAYS.between(d.toLocalDate(), today)).max().orElse(0);
            boolean stale = oldest >= RETURN_STALE_DAYS;
            list.add(new Attention("open-returns", stale ? "danger" : "warn",
                    returns.size() + " return(s) open",
                    (stale ? "One has been open " + oldest + " days. " : "")
                            + "When a parcel arrives, record the refund. The marketplace expects it within 2 business days.",
                    returns.size(), null, "RETURN_REQUESTED"));
        }

        List<SalesOrder> lossOrders = current.stream()
                .filter(o -> counted(o) && o.getRefund() == null && profit(o).signum() < 0).toList();
        if (!lossOrders.isEmpty()) {
            BigDecimal lost = money(lossOrders.stream().map(OrdersDashboardCalc::profit).reduce(BigDecimal.ZERO, BigDecimal::add).abs());
            String worst = lossItems.isEmpty() ? "" : " Worst: " + lossItems.get(0).getItemTitle()
                    + (lossItems.get(0).getCause() == null ? "" : " (" + lossItems.get(0).getCause().toLowerCase(Locale.ROOT) + ")") + ".";
            list.add(new Attention("losses", "danger", lossOrders.size() + " order(s) sold at a loss",
                    "Lost " + fmt(lost, currency) + " in this period." + worst, lossOrders.size(), lost, "LOSS"));
        }

        int waiting = all.stream().filter(o -> o.isActive() && o.getShortageQty() != null)
                .mapToInt(SalesOrder::getShortageQty).sum();
        if (waiting > 0) {
            long n = all.stream().filter(o -> o.isActive() && o.getShortageQty() != null && o.getShortageQty() > 0).count();
            list.add(new Attention("waiting", "violet", waiting + " unit(s) sold while out of stock",
                    "On " + n + " order(s). They're filled automatically when a purchase arrives.", (int) n, null, "WAITING"));
        }

        if (now.getFeeRate() != null && before.getFeeRate() != null && before.getOrders() > 0
                && now.getFeeRate().subtract(before.getFeeRate()).compareTo(FEE_RISE_POINTS) >= 0) {
            list.add(new Attention("fee-rise", "warn", "Marketplace fees rose to " + now.getFeeRate().toPlainString() + "% of sales",
                    "Up from " + before.getFeeRate().toPlainString() + "% last period. Check promoted listings and category fees.",
                    0, null, null));
        }

        long formulaErrors = current.stream().filter(o -> counted(o) && o.getProfitError() != null).count();
        if (formulaErrors > 0) {
            list.add(new Attention("formula", "warn", formulaErrors + " order(s) couldn't use your profit formula",
                    "Their profit is worked out as order earning - item cost instead. Check the client's profit formula.",
                    (int) formulaErrors, null, null));
        }

        long autoFilled = all.stream().filter(o -> o.getRefund() != null && o.getRefund().isAutoFilled()).count();
        if (autoFilled > 0) {
            list.add(new Attention("refund-details", "info", autoFilled + " older refund(s) need their real amounts",
                    "They were filled in automatically without the return label or marketplace fee credit.", (int) autoFilled, null, "REFUNDS"));
        }

        if (best != null) {
            DayOfWeek dow = best.getDate().getDayOfWeek();
            list.add(new Attention("best-day", "ok", "Best day: " + dow.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                    + " " + best.getDate().getDayOfMonth() + " " + best.getDate().getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
                    + " made " + fmt(best.getNetProfit(), currency) + " profit",
                    best.getOrders() + " order(s) that day. Nice work!", best.getOrders(), best.getNetProfit(), null));
        }
        return list;
    }

    // ================================================================ helpers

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

    public static String fmtPublic(BigDecimal v, String currency) {
        return fmt(v, currency);
    }

    static String fmt(BigDecimal v, String currency) {
        return (StringUtils.isNullOrEmpty(currency) ? "" : currency + " ") + money(v).toPlainString();
    }
}
