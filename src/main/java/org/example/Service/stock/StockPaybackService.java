package org.example.Service.stock;

import lombok.RequiredArgsConstructor;
import org.example.bean.response.BatchView;
import org.example.bean.response.ItemStockView;
import org.example.bean.response.PaybackView;
import org.example.bean.response.PurchaseOrderView;
import org.example.bean.response.StockDashboardView;
import org.example.entity.Item;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.SalesOrder;
import org.example.entity.StockBatch;
import org.example.enums.PurchaseOrderStatus;
import org.example.repository.SalesOrderRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Fills in "money tied up / payback" on purchases, deliveries and the stock dashboard (maths in PaybackCalc). */
@Service
@RequiredArgsConstructor
public class StockPaybackService {

    /** Rows shown on the dashboard. */
    static final int DASHBOARD_ROWS = 8;

    private final SalesOrderRepository orderRepository;

    /** Sales that took units from these batches, per batch id. */
    public Map<String, List<SalesOrder>> ordersByBatch(Collection<String> batchIds) {
        Map<String, List<SalesOrder>> out = new HashMap<>();
        List<String> ids = batchIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return out;
        }
        for (SalesOrder o : orderRepository.findByAllocationsBatchIdIn(ids)) {
            if (o.getAllocations() == null) {
                continue;
            }
            o.getAllocations().stream().map(a -> a.getBatchId()).filter(Objects::nonNull).distinct()
                    .forEach(id -> out.computeIfAbsent(id, k -> new ArrayList<>()).add(o));
        }
        return out;
    }

    /** Received purchases get a payback for the whole purchase and for each line. */
    public void fillPurchases(Collection<PurchaseOrderView> views, Map<String, StockBatch> batches, LocalDate today) {
        List<PurchaseOrderView> received = views.stream()
                .filter(v -> v.getPurchaseOrder() != null && v.getPurchaseOrder().getStatus() == PurchaseOrderStatus.RECEIVED).toList();
        if (received.isEmpty()) {
            return;
        }
        Map<String, List<SalesOrder>> orders = ordersByBatch(received.stream()
                .flatMap(v -> v.getLines().stream()).map(l -> l.getLine().getBatchId()).toList());
        for (PurchaseOrderView v : received) {
            String currency = v.getPurchaseOrder().getCurrencyType();
            LocalDate start = v.getPurchaseOrder().getReceivedDate();
            PaybackCalc.Acc total = new PaybackCalc.Acc(currency);
            for (PurchaseOrderView.LineView lv : v.getLines()) {
                PurchaseOrderLine line = lv.getLine();
                StockBatch batch = line.getBatchId() == null ? null : batches.get(line.getBatchId());
                PaybackCalc.Acc acc = new PaybackCalc.Acc(currency);
                if (batch != null) {
                    acc.addBatch(batch, orders.getOrDefault(batch.getId(), List.of()));
                } else {
                    // Nothing sellable arrived: the whole line (and no shipping share) is lost.
                    BigDecimal unit = line.getUnitCost() == null ? BigDecimal.ZERO : line.getUnitCost();
                    int ordered = line.getQtyOrdered() == null ? 0 : line.getQtyOrdered();
                    acc.addLost(unit.multiply(BigDecimal.valueOf(ordered)), start);
                }
                lv.setPayback(PaybackCalc.finish(acc, today));
                total.add(acc);
            }
            v.setPayback(PaybackCalc.finish(total, today));
        }
    }

    /** An item's deliveries, each with its payback, and the item's total. */
    public void fillItem(ItemStockView view, List<BatchView> batches, LocalDate today) {
        if (batches == null || batches.isEmpty()) {
            return;
        }
        Map<String, List<SalesOrder>> orders = ordersByBatch(batches.stream().map(b -> b.getBatch().getId()).toList());
        String currency = view.getItem() == null ? null : view.getItem().getCurrencyType();
        PaybackCalc.Acc total = new PaybackCalc.Acc(currency);
        for (BatchView bv : batches) {
            StockBatch b = bv.getBatch();
            PaybackCalc.Acc acc = new PaybackCalc.Acc(b.getCurrencyType() != null ? b.getCurrencyType() : currency);
            acc.addBatch(b, orders.getOrDefault(b.getId(), List.of()));
            bv.setPayback(PaybackCalc.finish(acc, today));
            if (currency == null || b.getCurrencyType() == null || currency.equalsIgnoreCase(b.getCurrencyType())) {
                total.add(acc);
            }
        }
        view.setPayback(PaybackCalc.finish(total, today));
    }

    /** Dashboard card: deliveries still paying back, worst first, and how fast the paid-back ones did it. */
    public StockDashboardView.PaybackSummary summary(List<StockBatch> batches, Map<String, Item> items, String currency,
                                                     LocalDate from, LocalDate to, LocalDate today) {
        StockDashboardView.PaybackSummary s = new StockDashboardView.PaybackSummary();
        Map<String, List<SalesOrder>> orders = ordersByBatch(batches.stream().map(StockBatch::getId).toList());
        List<StockDashboardView.PaybackRow> open = new ArrayList<>();
        long paidDays = 0;
        for (StockBatch b : batches) {
            PaybackView p = PaybackCalc.finish(new PaybackCalc.Acc(currency).addBatch(b, orders.getOrDefault(b.getId(), List.of())), today);
            if (PaybackCalc.PAID_BACK.equals(p.getStatus())) {
                if (p.getPaidBackOn() != null && !p.getPaidBackOn().isBefore(from) && !p.getPaidBackOn().isAfter(to)) {
                    s.setPaidBackInPeriod(s.getPaidBackInPeriod() + 1);
                    paidDays += p.getDaysToPayBack() == null ? 0 : p.getDaysToPayBack();
                }
                continue;
            }
            if (p.getRemainingUnits() <= 0 || p.getInvested().signum() <= 0) {
                continue; // sold out without paying back: a finished loss, shown with the loss items
            }
            StockDashboardView.PaybackRow row = new StockDashboardView.PaybackRow();
            Item item = items.get(b.getItemId());
            row.setBatchId(b.getId());
            row.setBatchNumber(b.getBatchNumber());
            row.setItemId(b.getItemId());
            row.setItemTitle(item == null ? null : item.getItemTitle());
            row.setPurchaseOrderId(b.getPurchaseOrderId());
            row.setPurchaseOrderCode(b.getPurchaseOrderCode());
            row.setPayback(p);
            open.add(row);
            s.setToRecover(s.getToRecover().add(p.getToRecover()));
            s.setOnShelf(s.getOnShelf().add(p.getOnShelf()));
            if (PaybackCalc.WONT_PAY_BACK.equals(p.getStatus())) {
                s.setWontPayBack(s.getWontPayBack() + 1);
            } else if (PaybackCalc.NO_SALES.equals(p.getStatus())) {
                s.setNoSales(s.getNoSales() + 1);
            }
        }
        if (s.getPaidBackInPeriod() > 0) {
            s.setAvgDaysToPayBack((int) Math.round((double) paidDays / s.getPaidBackInPeriod()));
        }
        open.sort(Comparator.comparingInt((StockDashboardView.PaybackRow r) -> rank(r.getPayback()))
                .thenComparing(r -> r.getPayback().getProjectedDaysToPayBack() == null ? Integer.MAX_VALUE : -r.getPayback().getProjectedDaysToPayBack())
                .thenComparing(r -> r.getPayback().getStartDate(), Comparator.nullsLast(Comparator.naturalOrder())));
        s.setOpen(open.size());
        s.setRows(open.stream().limit(DASHBOARD_ROWS).toList());
        s.setToRecover(s.getToRecover().setScale(2, RoundingMode.HALF_UP));
        s.setOnShelf(s.getOnShelf().setScale(2, RoundingMode.HALF_UP));
        return s;
    }

    private static int rank(PaybackView p) {
        return switch (p.getStatus()) {
            case PaybackCalc.WONT_PAY_BACK -> 0;
            case PaybackCalc.NO_SALES -> 1;
            default -> 2;
        };
    }
}
