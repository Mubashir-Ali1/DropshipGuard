package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.ReorderService;
import org.example.Service.StockService;
import org.example.Service.dashboard.OrdersDashboardCalc;
import org.example.Service.notification.StockAlertCreatedEvent;
import org.example.Service.reorder.ReorderCalculator;
import org.example.Service.stock.StockLedger;
import org.example.Util.StringUtils;
import org.example.bean.requests.ReorderItemSettingsReqParam;
import org.example.bean.requests.ReorderSettingsReqParam;
import org.example.bean.response.ItemStockView;
import org.example.bean.response.ReorderItemView;
import org.example.bean.response.ReorderReportView;
import org.example.bean.response.ReorderSettingsView;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.entity.PurchaseOrder;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.ReorderSettings;
import org.example.entity.SalesOrder;
import org.example.entity.StockAlert;
import org.example.enums.PurchaseOrderStatus;
import org.example.enums.ReorderStatus;
import org.example.enums.StockAlertType;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.example.repository.PurchaseOrderRepository;
import org.example.repository.ReorderSettingsRepository;
import org.example.repository.SalesOrderRepository;
import org.example.repository.StockAlertRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ReorderServiceImpl implements ReorderService {

    private static final Logger LOG = LoggerFactory.getLogger(ReorderServiceImpl.class);

    static final int MIN_WINDOW = 7, MAX_WINDOW = 365;
    static final int MIN_LEAD = 1, MAX_LEAD = 365;
    static final int MIN_SAFETY = 0, MAX_SAFETY = 180;
    static final int MIN_COVER = 1, MAX_COVER = 365;
    /** Lead time is the average of the supplier's last few deliveries. */
    static final int LEAD_SAMPLES = 5;
    /** A reorder alert for the same item is not repeated within this many days. */
    static final int ALERT_REPEAT_DAYS = 7;

    private final ClientRepository clientRepository;
    private final ItemRepository itemRepository;
    private final SalesOrderRepository orderRepository;
    private final PurchaseOrderRepository poRepository;
    private final ReorderSettingsRepository settingsRepository;
    private final StockAlertRepository alertRepository;
    private final StockService stockService;
    private final ApplicationEventPublisher eventPublisher;

    // ================================================================ read

    @Override
    public CommonView getSuggestions(String zone, String clientId) {
        Client client = requireClient(clientId);
        ReorderReportView report = buildReport(client, LocalDate.now(), null);
        return new CommonView(200, summaryMessage(report), report);
    }

    @Override
    public CommonView getCount(String zone, String clientId) {
        Client client = requireClient(clientId);
        ReorderReportView report = buildReport(client, LocalDate.now(), null);
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("orderNow", report.getOrderNow());
        counts.put("orderSoon", report.getOrderSoon());
        counts.put("total", report.getOrderNow() + report.getOrderSoon());
        return new CommonView(200, "Reorder count fetched successfully", counts);
    }

    @Override
    public CommonView getSettings(String zone, String clientId) {
        requireClient(clientId);
        return new CommonView(200, "Reorder settings fetched successfully", ReorderSettingsView.of(settingsOf(clientId)));
    }

    // ================================================================ write

    @Override
    public CommonView updateSettings(String zone, String clientId, ReorderSettingsReqParam req) {
        requireClient(clientId);
        if (req == null) {
            throw BusinessException.badRequest("Nothing to save");
        }
        ReorderSettings s = settingsOf(clientId);
        if (req.getSalesWindowDays() != null) {
            s.setSalesWindowDays(range(req.getSalesWindowDays(), MIN_WINDOW, MAX_WINDOW, "Sales period"));
        }
        if (req.getLeadTimeDays() != null) {
            s.setLeadTimeDays(range(req.getLeadTimeDays(), MIN_LEAD, MAX_LEAD, "Default delivery time"));
        }
        if (req.getSafetyDays() != null) {
            s.setSafetyDays(range(req.getSafetyDays(), MIN_SAFETY, MAX_SAFETY, "Safety days"));
        }
        if (req.getCoverDays() != null) {
            s.setCoverDays(range(req.getCoverDays(), MIN_COVER, MAX_COVER, "Days to cover"));
        }
        s.setUpdatedDate(LocalDateTime.now());
        ReorderSettings saved = settingsRepository.save(s);
        return new CommonView(200, "Reorder settings saved. Suggestions are updated.", ReorderSettingsView.of(saved));
    }

    @Override
    public CommonView updateItemSettings(String zone, String clientId, String itemId, ReorderItemSettingsReqParam req) {
        Client client = requireClient(clientId);
        if (StringUtils.isNullOrEmpty(itemId)) {
            throw BusinessException.badRequest("itemId is required");
        }
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> BusinessException.notFound("Item not found. It may have been deleted."));
        if (!Objects.equals(item.getClientId(), clientId)) {
            throw BusinessException.badRequest("This item belongs to another client");
        }
        ReorderItemSettingsReqParam body = req == null ? new ReorderItemSettingsReqParam() : req;
        ReorderSettings s = settingsOf(clientId);
        if (s.getItems() == null) {
            s.setItems(new HashMap<>());
        }
        String message;
        if (body.isReset()) {
            s.getItems().remove(itemId);
            message = item.getItemTitle() + " now uses the default settings";
        } else {
            ReorderSettings.ItemReorderSetting o = new ReorderSettings.ItemReorderSetting();
            if (body.getLeadTimeDays() != null) {
                o.setLeadTimeDays(range(body.getLeadTimeDays(), MIN_LEAD, MAX_LEAD, "Delivery time"));
            }
            if (body.getSafetyDays() != null) {
                o.setSafetyDays(range(body.getSafetyDays(), MIN_SAFETY, MAX_SAFETY, "Safety days"));
            }
            if (body.getCoverDays() != null) {
                o.setCoverDays(range(body.getCoverDays(), MIN_COVER, MAX_COVER, "Days to cover"));
            }
            o.setExcluded(body.isExcluded());
            o.setExcludedReason(body.isExcluded() ? trim(body.getExcludedReason(), 200) : null);
            ReorderSettings.ItemReorderSetting before = s.itemSetting(itemId);
            boolean wasExcluded = before != null && before.isExcluded();
            if (o.isEmpty()) {
                s.getItems().remove(itemId);
            } else {
                s.getItems().put(itemId, o);
            }
            if (o.isExcluded() && !wasExcluded) {
                message = item.getItemTitle() + " is left out of reorder suggestions and alerts";
            } else if (!o.isExcluded() && wasExcluded) {
                message = item.getItemTitle() + " is back in reorder suggestions";
            } else {
                message = "Reorder settings saved for " + item.getItemTitle();
            }
        }
        s.setUpdatedDate(LocalDateTime.now());
        settingsRepository.save(s);
        ReorderReportView one = buildReport(client, LocalDate.now(), Set.of(itemId));
        return new CommonView(200, message, one.getItems().isEmpty() ? null : one.getItems().get(0));
    }

    @Override
    public ReorderReportView reportFor(Client client) {
        return buildReport(client, LocalDate.now(), null);
    }

    // ================================================================ alerts

    @Override
    public void checkItem(String itemId) {
        Item item = StringUtils.isNullOrEmpty(itemId) ? null : itemRepository.findById(itemId).orElse(null);
        if (item == null) {
            return;
        }
        Client client = clientRepository.findById(Objects.toString(item.getClientId(), "")).orElse(null);
        if (client == null) {
            return;
        }
        ReorderReportView report = buildReport(client, LocalDate.now(), Set.of(itemId));
        report.getItems().forEach(v -> alertIfNeeded(item, v));
    }

    @Override
    public void checkAllClients() {
        int raised = 0;
        for (Client client : clientRepository.findAll()) {
            try {
                ReorderReportView report = buildReport(client, LocalDate.now(), null);
                Map<String, Item> items = itemRepository.findByClientId(client.getId()).stream()
                        .collect(Collectors.toMap(Item::getId, Function.identity(), (a, b) -> a));
                for (ReorderItemView v : report.getItems()) {
                    Item item = items.get(v.getItemId());
                    if (item != null && alertIfNeeded(item, v)) {
                        raised++;
                    }
                }
            } catch (Exception ex) {
                // One broken client must not stop the others.
                LOG.error("Reorder check failed for client {}", client.getId(), ex);
            }
        }
        if (raised > 0) {
            LOG.info("Reorder check raised {} alert(s)", raised);
        }
    }

    private boolean alertIfNeeded(Item item, ReorderItemView v) {
        if (v.getStatus() != ReorderStatus.ORDER_NOW || v.isExcluded()) {
            return false;
        }
        if (alertRepository.existsByItemIdAndTypeAndCreatedDateAfter(item.getId(), StockAlertType.REORDER,
                LocalDateTime.now().minusDays(ALERT_REPEAT_DAYS))) {
            return false;
        }
        StockAlert alert = new StockAlert();
        alert.setClientId(item.getClientId());
        alert.setItemId(item.getId());
        alert.setItemNumber(item.getItemNumber());
        alert.setItemTitle(item.getItemTitle());
        alert.setType(StockAlertType.REORDER);
        alert.setRemainingQty(v.getStock());
        alert.setThreshold(v.getReorderPoint());
        alert.setShortageQty(v.getBackordered());
        alert.setMessage("Time to reorder " + item.getItemTitle() + " (" + item.getItemNumber() + "). " + v.getReason()
                + (v.getSuggestedQty() > 0 ? " Suggested: order " + v.getSuggestedQty() + " unit(s)"
                   + (StringUtils.isNullOrEmpty(v.getSupplierName()) ? "" : " from " + v.getSupplierName()) + "." : ""));
        alert.setCreatedDate(LocalDateTime.now());
        StockAlert saved = alertRepository.save(alert);
        eventPublisher.publishEvent(new StockAlertCreatedEvent(saved.getId()));
        return true;
    }

    // ================================================================ the report

    /**
     * @param onlyItemIds limit to these items (null = all of the client's items)
     */
    ReorderReportView buildReport(Client client, LocalDate today, Collection<String> onlyItemIds) {
        String clientId = client.getId();
        ReorderSettings settings = settingsOf(clientId);
        int window = clamp(settings.getSalesWindowDays(), MIN_WINDOW, MAX_WINDOW);

        List<Item> items = itemRepository.findByClientId(clientId).stream()
                .filter(i -> onlyItemIds == null || onlyItemIds.contains(i.getId()))
                .toList();
        ReorderReportView report = new ReorderReportView();
        report.setClientId(clientId);
        report.setCurrency(firstNonBlank(client.getClientCurrency(), "USD"));
        report.setRoiTarget(client.getRoiTarget() == null ? Client.DEFAULT_ROI_TARGET : client.getRoiTarget());
        report.setToday(today);
        report.setGeneratedAt(LocalDateTime.now());
        report.setSettings(ReorderSettingsView.of(settings));
        report.setItemCount(items.size());
        if (items.isEmpty()) {
            report.setNoSalesInWindow(true);
            return report;
        }

        Map<String, ItemStockView> stockById = stockService.buildViews(items).stream()
                .collect(Collectors.toMap(v -> v.getItem().getId(), Function.identity(), (a, b) -> a));

        // ── sales in the window ──
        LocalDate windowStart = today.minusDays(window - 1L);
        LocalDate weekStart = today.minusDays(6);
        Map<String, SalesStats> sales = new HashMap<>();
        List<SalesOrder> orders = orderRepository.findByClientIdAndOrderDateGreaterThanEqualAndStatusNotIn(
                clientId, windowStart.atStartOfDay(), StockLedger.TERMINAL);
        for (SalesOrder o : orders) {
            if (o.getItemId() == null || o.getQuantity() == null || o.getQuantity() <= 0 || o.getOrderDate() == null) {
                continue;
            }
            SalesStats st = sales.computeIfAbsent(o.getItemId(), k -> new SalesStats());
            LocalDate d = o.getOrderDate().toLocalDate();
            st.units += o.getQuantity();
            st.orders++;
            st.profit = st.profit.add(OrdersDashboardCalc.profit(o));
            st.roiCost = st.roiCost.add(OrdersDashboardCalc.roiCost(o));
            st.estimated |= o.isProfitEstimated();
            if (!d.isBefore(weekStart)) {
                st.units7 += o.getQuantity();
            }
            if (st.firstSale == null || d.isBefore(st.firstSale)) {
                st.firstSale = d;
            }
        }
        report.setNoSalesInWindow(orders.isEmpty());

        // ── purchases: incoming, supplier, last price, delivery times ──
        List<PurchaseOrder> purchases = poRepository.findByClientIdOrderByOrderDateDescPoNumberDesc(clientId); // newest first
        Map<String, List<String>> incomingCodes = new HashMap<>();
        Map<String, PurchaseOrder> latestPoByItem = new HashMap<>();
        Map<String, PurchaseOrderLine> latestLineByItem = new HashMap<>();
        for (PurchaseOrder po : purchases) {
            if (po.getStatus() == PurchaseOrderStatus.CANCELLED || po.getLines() == null) {
                continue;
            }
            for (PurchaseOrderLine line : po.getLines()) {
                if (line.getItemId() == null) {
                    continue;
                }
                latestPoByItem.putIfAbsent(line.getItemId(), po);
                latestLineByItem.putIfAbsent(line.getItemId(), line);
                if (po.getStatus() != null && po.getStatus().isOpen()) {
                    incomingCodes.computeIfAbsent(line.getItemId(), k -> new ArrayList<>()).add(po.getCode());
                }
            }
        }
        Map<String, LeadTime> leadBySupplier = new HashMap<>();
        Map<String, LeadTime> leadByItem = new HashMap<>();
        learnLeadTimes(purchases, leadBySupplier, leadByItem);

        for (Item item : items) {
            ItemStockView sv = stockById.get(item.getId());
            if (sv == null) {
                continue;
            }
            report.getItems().add(itemView(item, sv, settings, window, today, sales.get(item.getId()),
                    latestPoByItem.get(item.getId()), latestLineByItem.get(item.getId()),
                    incomingCodes.getOrDefault(item.getId(), List.of()), leadBySupplier, leadByItem, report.getCurrency()));
        }

        report.getItems().sort(Comparator
                .comparing(ReorderItemView::getStatus)
                .thenComparing(ReorderItemView::getDaysUntilOrderBy, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(v -> Objects.toString(v.getItemTitle(), "").toLowerCase(Locale.ROOT)));
        totals(report);
        return report;
    }

    private ReorderItemView itemView(Item item, ItemStockView sv, ReorderSettings settings, int window, LocalDate today,
                                     SalesStats st, PurchaseOrder latestPo, PurchaseOrderLine latestLine,
                                     List<String> incomingCodes, Map<String, LeadTime> leadBySupplier,
                                     Map<String, LeadTime> leadByItem, String clientCurrency) {
        ReorderSettings.ItemReorderSetting o = settings.itemSetting(item.getId());
        SalesStats sales = st == null ? new SalesStats() : st;

        ReorderItemView v = new ReorderItemView();
        v.setItemId(item.getId());
        v.setItemTitle(item.getItemTitle());
        v.setItemNumber(item.getItemNumber());
        v.setCurrency(firstNonBlank(item.getCurrencyType(), latestPo == null ? null : latestPo.getCurrencyType(), clientCurrency));

        // Supplier: the latest purchase of this item knows best; the item record fills the gaps.
        String supplier = firstNonBlank(latestPo == null ? null : latestPo.getSupplierName(), item.getSupplierName());
        v.setSupplierName(supplier);
        v.setSupplierContact(latestPo == null ? null : latestPo.getSupplierContact());
        v.setSupplierPhone(firstNonBlank(latestPo == null ? null : latestPo.getSupplierPhone(), item.getSupplierPhone()));
        v.setSupplierEmail(firstNonBlank(latestPo == null ? null : latestPo.getSupplierEmail(), item.getSupplierEmail()));
        v.setSupplierLink(firstNonBlank(latestPo == null ? null : latestPo.getSupplierLink(), item.getSupplierLink()));

        // Delivery time: set for the item > learned from this supplier > learned from this item > default.
        LeadTime learned = supplier == null ? null : leadBySupplier.get(key(supplier));
        if (learned == null) {
            learned = leadByItem.get(item.getId());
        }
        if (o != null && o.getLeadTimeDays() != null) {
            v.setLeadTimeDays(o.getLeadTimeDays());
            v.setLeadTimeSource("ITEM");
        } else if (learned != null) {
            v.setLeadTimeDays(learned.days());
            v.setLeadTimeSource("SUPPLIER");
            v.setLeadTimeSamples(learned.samples());
        } else {
            v.setLeadTimeDays(clamp(settings.getLeadTimeDays(), MIN_LEAD, MAX_LEAD));
            v.setLeadTimeSource("DEFAULT");
        }
        v.setSafetyDays(o != null && o.getSafetyDays() != null ? o.getSafetyDays() : clamp(settings.getSafetyDays(), MIN_SAFETY, MAX_SAFETY));
        v.setCoverDays(o != null && o.getCoverDays() != null ? o.getCoverDays() : clamp(settings.getCoverDays(), MIN_COVER, MAX_COVER));
        v.setExcluded(o != null && o.isExcluded());
        v.setExcludedReason(o == null ? null : o.getExcludedReason());
        v.setCustomSettings(o != null && !o.isEmpty());

        // Days of data: a new item only has history since it was added (or since its first sale, if earlier).
        LocalDate start = today.minusDays(window - 1L);
        LocalDate since = item.getCreatedDate() == null ? null : item.getCreatedDate().toLocalDate();
        if (sales.firstSale != null && (since == null || sales.firstSale.isBefore(since))) {
            since = sales.firstSale;
        }
        int dataDays = since == null || since.isBefore(start) ? window
                : (int) Math.max(1, ChronoUnit.DAYS.between(since, today) + 1);
        dataDays = Math.min(window, dataDays);

        v.setUnitsSold(sales.units);
        v.setUnitsSold7(sales.units7);
        v.setOrderCount(sales.orders);
        if (sales.orders > 0) {
            v.setWindowProfit(sales.profit.setScale(2, RoundingMode.HALF_UP));
            v.setRoi(sales.roiCost.signum() > 0
                    ? sales.profit.multiply(BigDecimal.valueOf(100)).divide(sales.roiCost, 1, RoundingMode.HALF_UP) : null);
            v.setRoiEstimated(sales.estimated);
        }
        v.setDataDays(dataDays);
        v.setStock(Math.max(0, sv.getQtyRemaining()));
        v.setIncoming(Math.max(0, sv.getIncomingQty()));
        v.setBackordered(Math.max(0, sv.getBackorderedQty()));
        v.setIncomingPurchaseCodes(incomingCodes);

        ReorderCalculator.Result r = ReorderCalculator.calculate(new ReorderCalculator.Input(
                v.getStock(), v.getIncoming(), v.getBackordered(), sales.units, sales.units7, sales.orders, dataDays, window,
                v.getLeadTimeDays(), v.getSafetyDays(), v.getCoverDays(), v.isExcluded(), today));
        v.setStatus(r.status());
        v.setReason(v.isExcluded() && !StringUtils.isNullOrEmpty(v.getExcludedReason())
                ? "Left out of suggestions: " + v.getExcludedReason() : r.reason());
        v.setLowConfidence(r.lowConfidence());
        v.setDailyRate(r.dailyRate());
        v.setTrend(r.trend());
        v.setPosition(r.position());
        v.setDaysOfStockLeft(r.daysOfStockLeft());
        v.setDaysCovered(r.daysCovered());
        v.setRunOutDate(r.runOutDate());
        v.setOrderByDate(r.orderByDate());
        v.setDaysUntilOrderBy(r.daysUntilOrderBy());
        v.setReorderPoint(r.reorderPoint());
        v.setTargetStock(r.targetStock());
        v.setSuggestedQty(r.suggestedQty());

        // Prices: what was paid per unit last time, and what a unit really cost (with shipping).
        BigDecimal lastRealCost = sv.getLatestUnitCost() != null && sv.getLatestUnitCost().signum() > 0 ? sv.getLatestUnitCost() : null;
        BigDecimal lastPrice = latestLine != null && latestLine.getUnitCost() != null ? latestLine.getUnitCost() : lastRealCost;
        v.setLastUnitPrice(lastPrice == null ? null : lastPrice.setScale(2, RoundingMode.HALF_UP));
        BigDecimal unitForEstimate = lastRealCost != null ? lastRealCost : lastPrice;
        v.setLastRealCost(lastRealCost);
        v.setEstimatedCost(unitForEstimate == null || r.suggestedQty() == 0 ? null
                : unitForEstimate.multiply(BigDecimal.valueOf(r.suggestedQty())).setScale(2, RoundingMode.HALF_UP));
        return v;
    }

    private static void totals(ReorderReportView report) {
        Map<String, BigDecimal> spend = new LinkedHashMap<>();
        for (ReorderItemView v : report.getItems()) {
            switch (v.getStatus()) {
                case ORDER_NOW -> report.setOrderNow(report.getOrderNow() + 1);
                case ORDER_SOON -> report.setOrderSoon(report.getOrderSoon() + 1);
                case OK -> report.setOk(report.getOk() + 1);
                case NOT_ENOUGH_DATA -> report.setNotEnoughData(report.getNotEnoughData() + 1);
                case NO_SALES -> report.setNoSales(report.getNoSales() + 1);
                case OVERSTOCKED -> report.setOverstocked(report.getOverstocked() + 1);
                case EXCLUDED -> report.setExcluded(report.getExcluded() + 1);
            }
            if (v.getTrend() == ReorderCalculator.Trend.UP && !v.isExcluded()) {
                report.setSellingFaster(report.getSellingFaster() + 1);
            }
            boolean toOrder = v.getStatus() == ReorderStatus.ORDER_NOW || v.getStatus() == ReorderStatus.ORDER_SOON;
            if (toOrder && v.getSuggestedQty() > 0) {
                if (v.getEstimatedCost() == null) {
                    report.setItemsWithoutPrice(report.getItemsWithoutPrice() + 1);
                } else {
                    spend.merge(v.getCurrency(), v.getEstimatedCost(), BigDecimal::add);
                }
            }
        }
        spend.forEach((cur, amount) -> report.getEstimatedSpend()
                .add(new ReorderReportView.Money(cur, amount.setScale(2, RoundingMode.HALF_UP))));
    }

    /** Average delivery time of the last few received purchases, per supplier and per item. */
    private static void learnLeadTimes(List<PurchaseOrder> purchases, Map<String, LeadTime> bySupplier, Map<String, LeadTime> byItem) {
        List<PurchaseOrder> received = purchases.stream()
                .filter(p -> p.getStatus() == PurchaseOrderStatus.RECEIVED && p.getOrderDate() != null && p.getReceivedDate() != null)
                .sorted(Comparator.comparing(PurchaseOrder::getReceivedDate).reversed())
                .toList();
        Map<String, List<Integer>> supplierDays = new HashMap<>();
        Map<String, List<Integer>> itemDays = new HashMap<>();
        for (PurchaseOrder p : received) {
            // Same-day receipts still took some time; never learn 0 days.
            int days = (int) Math.max(1, ChronoUnit.DAYS.between(p.getOrderDate(), p.getReceivedDate()));
            if (!StringUtils.isNullOrEmpty(p.getSupplierName())) {
                List<Integer> list = supplierDays.computeIfAbsent(key(p.getSupplierName()), k -> new ArrayList<>());
                if (list.size() < LEAD_SAMPLES) {
                    list.add(days);
                }
            }
            if (p.getLines() != null) {
                for (PurchaseOrderLine l : p.getLines()) {
                    if (l.getItemId() == null) {
                        continue;
                    }
                    List<Integer> list = itemDays.computeIfAbsent(l.getItemId(), k -> new ArrayList<>());
                    if (list.size() < LEAD_SAMPLES) {
                        list.add(days);
                    }
                }
            }
        }
        supplierDays.forEach((k, list) -> bySupplier.put(k, LeadTime.of(list)));
        itemDays.forEach((k, list) -> byItem.put(k, LeadTime.of(list)));
    }

    private record LeadTime(int days, int samples) {
        static LeadTime of(List<Integer> days) {
            double avg = days.stream().mapToInt(Integer::intValue).average().orElse(1);
            return new LeadTime(clamp((int) Math.round(avg), MIN_LEAD, MAX_LEAD), days.size());
        }
    }

    private static final class SalesStats {
        int units;
        int units7;
        int orders;
        LocalDate firstSale;
        BigDecimal profit = BigDecimal.ZERO;
        BigDecimal roiCost = BigDecimal.ZERO;
        boolean estimated;
    }

    // ================================================================ helpers

    private Client requireClient(String clientId) {
        if (StringUtils.isNullOrEmpty(clientId)) {
            throw BusinessException.badRequest("clientId is required");
        }
        return clientRepository.findById(clientId)
                .orElseThrow(() -> BusinessException.notFound("Client not found. It may have been deleted."));
    }

    private ReorderSettings settingsOf(String clientId) {
        return settingsRepository.findByClientId(clientId).orElseGet(() -> ReorderSettings.defaults(clientId));
    }

    private static String summaryMessage(ReorderReportView r) {
        if (r.getItemCount() == 0) {
            return "No items yet. Add items and record sales to get reorder suggestions.";
        }
        int toOrder = r.getOrderNow() + r.getOrderSoon();
        if (toOrder == 0 && r.isNoSalesInWindow()) {
            return "No sales in the last " + r.getSettings().getSalesWindowDays()
                   + " days, so there is nothing to base suggestions on yet";
        }
        if (toOrder == 0) {
            return "Nothing to reorder right now";
        }
        return r.getOrderNow() + " item(s) to order now, " + r.getOrderSoon() + " soon";
    }

    private static int range(Integer value, int min, int max, String what) {
        if (value == null || value < min || value > max) {
            throw BusinessException.badRequest(what + " must be between " + min + " and " + max + " days");
        }
        return value;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String key(String supplier) {
        return supplier.trim().toLowerCase(Locale.ROOT);
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        String t = value.trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (!StringUtils.isNullOrEmpty(v) && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }
}
