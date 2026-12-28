package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.ReorderService;
import org.example.Service.StockDashboardService;
import org.example.Service.dashboard.DashboardMath;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.Service.dropship.DropshipProfitMath;
import org.example.Service.stock.StockLedger;
import org.example.Service.stock.StockSnapshotService;
import org.example.Util.StringUtils;
import org.example.bean.response.PurchaseOrderView;
import org.example.bean.response.ReorderItemView;
import org.example.bean.response.ReorderReportView;
import org.example.bean.response.StockDashboardView;
import org.example.bean.response.StockDashboardView.AgeBucket;
import org.example.bean.response.StockDashboardView.Attention;
import org.example.bean.response.StockDashboardView.ItemPerformance;
import org.example.bean.response.StockDashboardView.Kpis;
import org.example.bean.response.StockDashboardView.SeriesPoint;
import org.example.bean.response.StockDashboardView.SlowItem;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProfitRules;
import org.example.entity.Item;
import org.example.entity.PurchaseOrder;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.SalesOrder;
import org.example.entity.StockBatch;
import org.example.entity.StockSnapshot;
import org.example.enums.PurchaseOrderStatus;
import org.example.enums.ReorderStatus;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.example.repository.PurchaseOrderRepository;
import org.example.repository.SalesOrderRepository;
import org.example.repository.StockBatchRepository;
import org.example.repository.StockSnapshotRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StockDashboardServiceImpl implements StockDashboardService {

    private static final Logger LOG = LoggerFactory.getLogger(StockDashboardServiceImpl.class);

    static final int DEFAULT_DAYS = 15;

    /** The VA's share in percent: what the client's share (clientProfitShare) leaves. */
    static int vaSharePct(Client c) {
        return 100 - Math.max(0, Math.min(100, c.getClientProfitShare()));
    }
    static final int MAX_DAYS = 366;
    /** ABC needs a longer view than a short period to be meaningful. */
    static final int ABC_MIN_DAYS = 90;
    /** Damaged / missing units from purchases received in this many days count as "worth claiming". */
    static final int CLAIM_DAYS = 90;

    private final ClientRepository clientRepository;
    private final ItemRepository itemRepository;
    private final StockBatchRepository batchRepository;
    private final SalesOrderRepository orderRepository;
    private final PurchaseOrderRepository poRepository;
    private final StockSnapshotRepository snapshotRepository;
    private final ReorderService reorderService;
    private final MongoTemplate mongo;
    private final org.example.Service.stock.StockPaybackService paybackService;

    @Override
    public CommonView getDashboard(String zone, String clientId, LocalDate fromParam, LocalDate toParam) {
        if (StringUtils.isNullOrEmpty(clientId)) {
            throw BusinessException.badRequest("Choose a client first");
        }
        Client client = clientRepository.findById(clientId)
                .orElseThrow(() -> BusinessException.notFound("Client not found. It may have been deleted."));
        LocalDate today = LocalDate.now();
        LocalDate[] period = period(fromParam, toParam, today);
        StockDashboardView v = build(client, period[0], period[1], DashboardMath.days(period[0], period[1]), today);
        String message = v.getItemCount() == 0 ? "No items yet. Record a purchase to start."
                : v.isNoSalesInPeriod() ? "No sales in this period" : "Dashboard ready";
        return new CommonView(200, message, v);
    }

    /** Same rules everywhere: default last 15 days, end date no later than today, at most a year. */
    static LocalDate[] period(LocalDate fromParam, LocalDate toParam, LocalDate today) {
        LocalDate to = toParam == null || toParam.isAfter(today) ? today : toParam;
        LocalDate from = fromParam == null ? to.minusDays(DEFAULT_DAYS - 1L) : fromParam;
        if (from.isAfter(to)) {
            throw BusinessException.badRequest("The start date is after the end date");
        }
        if (from.isBefore(LocalDate.of(2000, 1, 1))) {
            throw BusinessException.badRequest("The start date looks wrong. Check the year.");
        }
        if (DashboardMath.days(from, to) > MAX_DAYS) {
            throw BusinessException.badRequest("Pick a period of at most one year");
        }
        return new LocalDate[]{from, to};
    }

    // ================================================================ phase 3: all clients

    @Override
    public CommonView getOverview(String zone, String userId, LocalDate fromParam, LocalDate toParam, java.util.Set<String> onlyClientIds) {
        if (StringUtils.isNullOrEmpty(userId)) {
            throw BusinessException.badRequest("userId is required");
        }
        LocalDate today = LocalDate.now();
        LocalDate[] period = period(fromParam, toParam, today);
        long days = DashboardMath.days(period[0], period[1]);
        org.example.bean.response.ClientsOverviewView o = new org.example.bean.response.ClientsOverviewView();
        o.setFrom(period[0]);
        o.setTo(period[1]);
        o.setDays(days);
        o.setGeneratedAt(LocalDateTime.now());

        ZoneId zoneId = zoneOf(zone);
        List<Client> clients = clientRepository.findByUserId(userId).stream()
                .filter(c -> onlyClientIds == null || onlyClientIds.contains(c.getId())).toList();
        Map<String, org.example.bean.response.ClientsOverviewView.CurrencyTotal> totals = new LinkedHashMap<>();
        for (Client c : clients) {
            org.example.bean.response.ClientsOverviewView.ClientHealth h = new org.example.bean.response.ClientsOverviewView.ClientHealth();
            h.setClientId(c.getId());
            h.setClientName(StringUtils.isNullOrEmpty(c.getClientName()) ? "(unnamed client)" : c.getClientName());
            h.setCurrency(StockSnapshotService.currencyOf(c));
            h.setProfitSharePct(vaSharePct(c));
            try {
                StockDashboardView v = build(c, period[0], period[1], days, today);
                fillHealth(h, v, dropshipFigures(c.getId(), period[0], period[1], days, zoneId),
                        org.example.Service.dashboard.ClientRoiCalc.adsCost(c.getMonthlyAdsCost(), period[0], period[1]),
                        org.example.Service.dashboard.ClientRoiCalc.adsCost(c.getMonthlyAdsCost(), period[0].minusDays(days), period[0].minusDays(1)));
            } catch (Exception ex) {
                // One client's data problem must not hide every other client.
                LOG.warn("Overview: client {} failed", c.getId(), ex);
                h.setStatus("FAILED");
                h.setGrade("FAILED");
                h.setError("This client's figures couldn't be worked out right now. Open its dashboard to see more, or try again.");
                o.setFailed(o.getFailed() + 1);
                o.getClients().add(h);
                continue;
            }
            switch (h.getGrade()) {
                case "HEALTHY" -> o.setHealthy(o.getHealthy() + 1);
                case "ATTENTION" -> o.setAttention(o.getAttention() + 1);
                case "AT_RISK" -> o.setAtRisk(o.getAtRisk() + 1);
                default -> o.setNotStarted(o.getNotStarted() + 1);
            }
            if ("OK".equals(h.getStatus())) {
                var t = totals.computeIfAbsent(h.getCurrency(), cur -> new org.example.bean.response.ClientsOverviewView.CurrencyTotal(
                        cur, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
                t.setClients(t.getClients() + 1);
                t.setSales(t.getSales().add(h.getSales()));
                t.setProfit(t.getProfit().add(h.getProfit()));
                t.setStockValue(t.getStockValue().add(h.getStockValue()));
                t.setVaShare(t.getVaShare().add(h.getVaShare()));
            }
            o.getClients().add(h);
        }
        totals.values().forEach(t -> {
            t.setSales(money(t.getSales()));
            t.setProfit(money(t.getProfit()));
            t.setStockValue(money(t.getStockValue()));
            t.setVaShare(money(t.getVaShare()));
        });
        o.setTotals(new ArrayList<>(totals.values()));
        // Worst first: at risk, then needs attention, healthy, not started, failed last; lowest score first.
        List<String> order = List.of("AT_RISK", "ATTENTION", "HEALTHY", "NOT_STARTED", "FAILED");
        o.getClients().sort(Comparator
                .comparingInt((org.example.bean.response.ClientsOverviewView.ClientHealth h) -> order.indexOf(h.getGrade()))
                .thenComparing(h -> h.getScore() == null ? 101 : h.getScore())
                .thenComparing(h -> h.getClientName().toLowerCase(java.util.Locale.ROOT)));

        String message;
        if (clients.isEmpty()) {
            message = "No clients yet. Add a client to start.";
        } else if (o.getFailed() == clients.size()) {
            message = "Couldn't work out any client's figures right now. Try again in a moment.";
        } else if (o.getFailed() > 0) {
            message = o.getFailed() + " client(s) couldn't be loaded; the others are shown.";
        } else if (o.getAtRisk() + o.getAttention() == 0) {
            message = "All clients look healthy";
        } else {
            message = (o.getAtRisk() + o.getAttention()) + " client(s) need attention";
        }
        return new CommonView(200, message, o);
    }

    /** One client's dropshipping figures for the period and the period before (same length). */
    public record DropshipFigures(boolean active, int orders, BigDecimal sales, BigDecimal profit, int lossOrders,
                           BigDecimal previousSales, BigDecimal previousProfit, BigDecimal roiCost, BigDecimal previousRoiCost) {
        static final DropshipFigures NONE = new DropshipFigures(false, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /**
     * Dropshipping orders of the period, counted like the Dropshipping dashboard: the order day in the user's time zone,
     * cancelled orders left out of the count, profit by the client's saved dropshipping formula.
     */
    public DropshipFigures dropshipFigures(String clientId, LocalDate from, LocalDate to, long days, ZoneId zone) {
        Query any = new Query(Criteria.where("clientId").is(clientId));
        boolean active = mongo.exists(any, DropshipDataService.PRODUCTS) || mongo.exists(any, DropshipDataService.ORDERS);
        if (!active) {
            return DropshipFigures.NONE;
        }
        LocalDate prevFrom = from.minusDays(days);
        Query q = new Query(Criteria.where("clientId").is(clientId)
                .and("date").gte(prevFrom.atStartOfDay(zone).toInstant()).lt(to.plusDays(1).atStartOfDay(zone).toInstant()));
        q.fields().include("date", "status", "itemPrice", "quantity", "shippingCharged", "shippingCost", "ebayFees", "adFees", "vat", "cancelledLoss",
                "otherCharges", "productCost",
                "refund", "supplierClaim");
        DropshipProfitRules rules = DropshipProfitFormulaService.savedRules(mongo, DropshipProfitFormulaService.Scope.DROPSHIP, clientId);
        int orders = 0;
        int losses = 0;
        BigDecimal sales = BigDecimal.ZERO, profit = BigDecimal.ZERO, prevSales = BigDecimal.ZERO, prevProfit = BigDecimal.ZERO;
        BigDecimal cost = BigDecimal.ZERO, prevCost = BigDecimal.ZERO;
        for (DropshipOrder o : mongo.find(q, DropshipOrder.class, DropshipDataService.ORDERS)) {
            if (o.getDate() == null) {
                continue;
            }
            BigDecimal p = DropshipProfitMath.profit(o, rules);
            BigDecimal sale = DropshipProfitMath.sale(o);
            BigDecimal c = DropshipProfitMath.roiCost(o, rules);
            if (o.getDate().atZone(zone).toLocalDate().isBefore(from)) {
                prevSales = prevSales.add(sale);
                prevProfit = prevProfit.add(p);
                prevCost = prevCost.add(c);
                continue;
            }
            cost = cost.add(c);
            if (!DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
                orders++;
            }
            if (p.compareTo(new BigDecimal("-0.004")) < 0) {
                losses++;
            }
            sales = sales.add(sale);
            profit = profit.add(p);
        }
        return new DropshipFigures(true, orders, money(sales), money(profit), losses, money(prevSales), money(prevProfit), money(cost), money(prevCost));
    }

    static ZoneId zoneOf(String zone) {
        try {
            return StringUtils.isNullOrEmpty(zone) ? ZoneId.systemDefault() : ZoneId.of(zone.trim());
        } catch (Exception e) {
            return ZoneId.systemDefault();
        }
    }

    /**
     * Stock and dropshipping together: sales, profit, margin, orders, changes, your share and the health score.
     * {@code ads} / {@code prevAds}: the client's monthly ads cost for the period and the one before, off the profit.
     */
    static void fillHealth(org.example.bean.response.ClientsOverviewView.ClientHealth h, StockDashboardView v, DropshipFigures d,
                           BigDecimal ads, BigDecimal prevAds) {
        h.setItemCount(v.getItemCount());
        h.setHasStock(v.getItemCount() > 0);
        h.setHasDropshipping(d.active());
        h.setStockOrders(v.getCurrent().getOrders());
        h.setStockSales(v.getCurrent().getRevenue());
        h.setStockProfit(v.getCurrent().getProfit());
        h.setDropshipOrders(d.orders());
        h.setDropshipSales(d.sales());
        h.setDropshipProfit(d.profit());

        BigDecimal sales = money(nz(v.getCurrent().getRevenue()).add(d.sales()));
        BigDecimal profit = money(nz(v.getCurrent().getProfit()).add(d.profit()).subtract(nz(ads)));
        BigDecimal prevSales = nz(v.getPrevious().getRevenue()).add(d.previousSales());
        BigDecimal prevProfit = nz(v.getPrevious().getProfit()).add(d.previousProfit()).subtract(nz(prevAds));
        h.setAdsCost(money(nz(ads)));
        BigDecimal margin = pct(profit, sales);
        h.setSales(sales);
        h.setProfit(profit);
        h.setMargin(margin);
        h.setOrders(v.getCurrent().getOrders() + d.orders());
        h.setSalesChangePct(DashboardMath.changePct(sales, prevSales));
        h.setProfitChangePct(DashboardMath.changePct(profit, prevProfit));
        h.setStockValue(v.getStockValueNow());
        h.setOrderNow(v.getOrderNow());
        h.setLatePurchases(v.getLatePurchases());
        int waiting = v.getWaitingUnits();
        h.setWaitingUnits(waiting);
        BigDecimal slow = v.getAging().stream().filter(a -> a.getMinDays() > DashboardMath.SLOW_DAYS)
                .map(AgeBucket::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        h.setSlowStockValue(money(slow));
        h.setLeaks(v.getLeaks() == null ? BigDecimal.ZERO : v.getLeaks().getTotal());
        h.setVaShare(profit.signum() > 0
                ? money(profit.multiply(BigDecimal.valueOf(h.getProfitSharePct())).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP))
                : money(BigDecimal.ZERO));
        // ROI: the client pays every cost; the VA's share comes off a profit, a loss stays with the client.
        BigDecimal roiCost = money(nz(v.getCurrent().getRoiCost()).add(nz(d.roiCost())).add(nz(ads)));
        h.setRoiCost(roiCost);
        h.setRoi(org.example.Service.dashboard.ClientRoiCalc.roi(profit, roiCost));
        h.setClientProfit(money(profit.subtract(h.getVaShare())));
        h.setClientRoi(org.example.Service.dashboard.ClientRoiCalc.roi(h.getClientProfit(), roiCost));
        h.setRoiTarget(v.getRoiTarget());
        int lossOrders = v.getAttention().stream().filter(a -> "losses".equals(a.getKey())).mapToInt(Attention::getCount).sum() + d.lossOrders();
        DashboardMath.Health health = DashboardMath.health(new DashboardMath.HealthInput(
                v.getItemCount(), sales, profit, margin, prevProfit,
                v.getOrderNow(), waiting, v.getLatePurchases(), v.getStockValueNow(), slow, lossOrders, d.active()));
        h.setScore(health.score());
        h.setGrade(health.grade());
        h.setReasons(new ArrayList<>(health.reasons()));
        h.setStatus("NOT_STARTED".equals(health.grade()) ? "NOT_STARTED" : "OK");
        if (!v.getWarnings().isEmpty()) {
            h.getReasons().add("Some figures were incomplete");
        }
    }

    public StockDashboardView build(Client client, LocalDate from, LocalDate to, long days, LocalDate today) {
        String clientId = client.getId();
        String currency = StockSnapshotService.currencyOf(client);
        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(days - 1);
        LocalDate abcFrom = to.minusDays(Math.max(ABC_MIN_DAYS, days) - 1);
        LocalDate loadFrom = prevFrom.isBefore(abcFrom) ? prevFrom : abcFrom;

        StockDashboardView v = new StockDashboardView();
        v.setClientId(clientId);
        v.setClientName(client.getClientName());
        v.setProfitSharePct(vaSharePct(client));
        v.setRoiTarget(client.getRoiTarget() == null ? Client.DEFAULT_ROI_TARGET : client.getRoiTarget());
        v.setCurrency(currency);
        v.setFrom(from);
        v.setTo(to);
        v.setDays(days);
        v.setPreviousFrom(prevFrom);
        v.setPreviousTo(prevTo);
        v.setGeneratedAt(LocalDateTime.now());

        // ── items in the client's currency (others can't be summed with them) ──
        List<Item> items = itemRepository.findByClientId(clientId);
        Map<String, Item> itemById = items.stream().collect(Collectors.toMap(Item::getId, Function.identity(), (a, b) -> a));
        java.util.Set<String> sameCurrency = items.stream()
                .filter(i -> StringUtils.isNullOrEmpty(i.getCurrencyType()) || currency.equalsIgnoreCase(i.getCurrencyType()))
                .map(Item::getId).collect(Collectors.toSet());
        v.setItemCount(items.size());
        v.setOtherCurrencyItems(items.size() - sameCurrency.size());

        // ── orders (refunded kept apart: they only add what they kept and lost to profit; cancelled only their kept loss) ──
        List<SalesOrder> loaded = orderRepository.findInRange(
                clientId, loadFrom.atStartOfDay(), to.plusDays(1).atStartOfDay(), java.util.EnumSet.noneOf(org.example.enums.OrderStatus.class));
        List<SalesOrder> orders = new ArrayList<>();
        List<SalesOrder> refundedOrders = new ArrayList<>();
        int otherCurrency = 0;
        for (SalesOrder o : loaded) {
            if (o.getOrderDate() == null) {
                continue;
            }
            String oc = StringUtils.isNullOrEmpty(o.getCurrencyType()) ? currency : o.getCurrencyType();
            if (!currency.equalsIgnoreCase(oc)) {
                if (in(o, from, to)) {
                    otherCurrency++;
                }
                continue;
            }
            if (o.getStatus() == org.example.enums.OrderStatus.CANCELLED) {
                if (org.example.Service.dashboard.OrdersDashboardCalc.cancelledLoss(o).signum() > 0) {
                    refundedOrders.add(o);
                }
                continue;
            }
            if (o.getStatus() == org.example.enums.OrderStatus.REFUNDED) {
                refundedOrders.add(o);
                continue;
            }
            orders.add(o);
        }
        v.setOtherCurrencyOrders(otherCurrency);
        List<SalesOrder> current = orders.stream().filter(o -> in(o, from, to)).toList();
        List<SalesOrder> previous = orders.stream().filter(o -> in(o, prevFrom, prevTo)).toList();
        List<SalesOrder> refundedNow = refundedOrders.stream().filter(o -> in(o, from, to)).toList();
        v.setCurrent(kpis(current, refundedNow));
        v.setPrevious(kpis(previous, refundedOrders.stream().filter(o -> in(o, prevFrom, prevTo)).toList()));
        v.setNoSalesInPeriod(current.isEmpty());

        // ── chart ──
        DashboardMath.Granularity g = DashboardMath.granularity(days);
        v.setGranularity(g.name());
        for (DashboardMath.Bucket b : DashboardMath.buckets(from, to, g)) {
            List<SalesOrder> in = current.stream().filter(o -> b.contains(o.getOrderDate().toLocalDate())).toList();
            Kpis k = kpis(in, refundedNow.stream().filter(o -> b.contains(o.getOrderDate().toLocalDate())).toList());
            v.getSeries().add(new SeriesPoint(b.start(), b.end(), k.getRevenue(), k.getProfit(), k.getUnits(), k.getOrders()));
        }

        // ── ABC over a longer window ──
        Map<String, BigDecimal> abcProfit = new HashMap<>();
        for (SalesOrder o : orders) {
            if (in(o, abcFrom, to) && o.getItemId() != null) {
                abcProfit.merge(o.getItemId(), profitOf(o), BigDecimal::add);
            }
        }
        Map<String, DashboardMath.Abc> abc = DashboardMath.abc(abcProfit);
        v.setAbc(abcSummary(abc, abcProfit, itemById, abcFrom, to));

        // ── stock (as of now) ──
        List<StockBatch> batches = batchRepository.findByClientId(clientId).stream()
                .filter(b -> sameCurrency.contains(b.getItemId())).toList();
        int unitsNow = 0;
        BigDecimal valueNow = BigDecimal.ZERO;
        Map<String, Integer> stockByItem = new HashMap<>();
        for (StockBatch b : batches) {
            int left = nz(b.getQtyRemaining());
            if (left <= 0) {
                continue;
            }
            unitsNow += left;
            valueNow = valueNow.add(b.landedUnitCost().multiply(BigDecimal.valueOf(left)));
            stockByItem.merge(b.getItemId(), left, Integer::sum);
        }
        v.setStockUnitsNow(unitsNow);
        v.setStockValueNow(money(valueNow));

        // ── item performance ──
        Map<String, ItemPerformance> perf = new LinkedHashMap<>();
        for (SalesOrder o : current) {
            if (o.getItemId() == null) {
                continue;
            }
            ItemPerformance p = perf.computeIfAbsent(o.getItemId(), id -> {
                ItemPerformance n = new ItemPerformance();
                Item it = itemById.get(id);
                n.setItemId(id);
                n.setItemTitle(it != null ? it.getItemTitle() : o.getItemTitle());
                n.setItemNumber(it != null ? it.getItemNumber() : o.getItemNumber());
                return n;
            });
            p.setUnits(p.getUnits() + nz(o.getQuantity()));
            p.setOrders(p.getOrders() + 1);
            p.setRevenue(p.getRevenue().add(o.netRevenue()));
            p.setCogs(p.getCogs().add(nz(o.getCostOfGoods())));
            p.setProfit(p.getProfit().add(profitOf(o)));
            p.setRoiCost(p.getRoiCost().add(roiCostOf(o)));
        }
        for (ItemPerformance p : perf.values()) {
            p.setRevenue(money(p.getRevenue()));
            p.setCogs(money(p.getCogs()));
            p.setProfit(money(p.getProfit()));
            p.setMargin(pct(p.getProfit(), p.getRevenue()));
            p.setRoiCost(money(p.getRoiCost()));
            p.setRoi(pct(p.getProfit(), p.getRoiCost()));
            p.setAbc(abc.getOrDefault(p.getItemId(), DashboardMath.Abc.C).name());
            p.setStockNow(stockByItem.getOrDefault(p.getItemId(), 0));
        }
        List<ItemPerformance> ranked = new ArrayList<>(perf.values());
        ranked.sort(Comparator.comparing(ItemPerformance::getProfit).reversed()
                .thenComparing(ItemPerformance::getRevenue, Comparator.reverseOrder()));
        v.setTopItems(ranked.stream().limit(10).toList());
        // Weakest: the lowest profit, but only items not already shown as top (unless everything is a loss).
        List<ItemPerformance> weakest = new ArrayList<>(ranked);
        weakest.sort(Comparator.comparing(ItemPerformance::getProfit).thenComparing(ItemPerformance::getMargin,
                Comparator.nullsLast(Comparator.naturalOrder())));
        java.util.Set<String> topIds = v.getTopItems().stream().map(ItemPerformance::getItemId).collect(Collectors.toSet());
        v.setBottomItems(weakest.stream()
                .filter(p -> ranked.size() > 10 ? !topIds.contains(p.getItemId()) : p.getProfit().signum() <= 0
                        || (p.getMargin() != null && p.getMargin().compareTo(BigDecimal.valueOf(10)) < 0))
                .limit(5).toList());

        // ── aging and slow stock ──
        fillAging(v, batches, itemById, abc, orders, today);

        // ── average stock, turnover, GMROI, sell-through ──
        int[] endUnits = new int[1];
        BigDecimal endValue = to.equals(today) ? valueNow : stockAt(to, batches, orders, unitsNow, valueNow, endUnits);
        if (to.equals(today)) {
            endUnits[0] = unitsNow;
        }
        int[] startUnits = new int[1];
        BigDecimal startValue = stockAt(from.minusDays(1), batches, orders, unitsNow, valueNow, startUnits);
        List<StockSnapshot> snaps = snapshotRepository.findByClientIdAndDateBetweenOrderByDateAsc(clientId, from, to);
        List<BigDecimal> values = snaps.stream().map(s -> nz(s.getValue())).collect(Collectors.toCollection(ArrayList::new));
        if (to.equals(today) && snaps.stream().noneMatch(s -> today.equals(s.getDate()))) {
            values.add(valueNow);
        }
        if (values.size() >= Math.max(2, (days + 1) / 2)) {
            BigDecimal sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            v.setAvgStockValue(money(sum.divide(BigDecimal.valueOf(values.size()), 6, RoundingMode.HALF_UP)));
            v.setAvgStockSource("SNAPSHOTS");
        } else {
            v.setAvgStockValue(money(startValue.add(endValue).divide(BigDecimal.valueOf(2), 6, RoundingMode.HALF_UP)));
            v.setAvgStockSource("ESTIMATE");
        }
        Kpis k = v.getCurrent();
        v.setTurnover(DashboardMath.annualTurnover(k.getCogs(), v.getAvgStockValue(), days));
        v.setDaysOfInventory(DashboardMath.daysOfInventory(k.getCogs(), v.getAvgStockValue(), days));
        v.setGmroi(DashboardMath.gmroi(k.getGrossProfit(), v.getAvgStockValue()));
        v.setSellThrough(DashboardMath.sellThrough(k.getUnits(), endUnits[0]));

        // ── purchases on the way ──
        List<PurchaseOrder> pos = poRepository.findByClientIdOrderByOrderDateDescPoNumberDesc(clientId);
        BigDecimal onTheWay = BigDecimal.ZERO;
        List<PurchaseOrder> late = new ArrayList<>();
        for (PurchaseOrder po : pos) {
            if (po.getStatus() == null || !po.getStatus().isOpen()) {
                continue;
            }
            String pc = StringUtils.isNullOrEmpty(po.getCurrencyType()) ? currency : po.getCurrencyType();
            if (!currency.equalsIgnoreCase(pc)) {
                continue;
            }
            v.setOpenPurchases(v.getOpenPurchases() + 1);
            BigDecimal goods = BigDecimal.ZERO;
            for (PurchaseOrderLine l : po.getLines() == null ? List.<PurchaseOrderLine>of() : po.getLines()) {
                goods = goods.add(nz(l.getUnitCost()).multiply(BigDecimal.valueOf(nz(l.getQtyOrdered()))));
                v.setUnitsOnTheWay(v.getUnitsOnTheWay() + nz(l.getQtyOrdered()));
            }
            onTheWay = onTheWay.add(goods).add(nz(po.getShippingCost()));
            if (po.getExpectedDate() != null && po.getExpectedDate().isBefore(today)) {
                late.add(po);
            }
        }
        v.setCashOnTheWay(money(onTheWay));
        v.setLatePurchases(late.size());

        // ── reorder ──
        List<ReorderItemView> reorderNow = List.of();
        ReorderReportView reorder = null;
        try {
            reorder = reorderService.reportFor(client);
            v.setOrderNow(reorder.getOrderNow());
            v.setOrderSoon(reorder.getOrderSoon());
            reorderNow = reorder.getItems().stream().filter(i -> i.getStatus() == ReorderStatus.ORDER_NOW).toList();
        } catch (Exception ex) {
            // The dashboard still works without the reorder part.
            LOG.warn("Reorder figures unavailable for client {}: {}", clientId, ex.getMessage());
            v.getWarnings().add("Reorder figures (stockout risk and the stock runway) couldn't be worked out right now.");
        }

        buildAttention(v, reorderNow, late, current, pos, today, currency);

        // ── phase 2: each part on its own, so one problem never blanks the whole dashboard ──
        final ReorderReportView reorderFinal = reorder;
        safe(v, "item health matrix", () -> v.setMatrix(matrix(perf.values(), days, stockByItem, itemById, current)));
        if (reorderFinal != null) {
            safe(v, "stock runway", () -> v.setRunway(runway(reorderFinal, pos, abc, today, currency)));
        }
        safe(v, "cost trends", () -> v.setCostTrends(costTrends(batches, itemById)));
        safe(v, "supplier scorecard", () -> v.setSuppliers(suppliers(pos, today, currency)));
        safe(v, "money leaks", () -> v.setLeaks(leaks(client, from, to, pos, current, currency, today)));
        safe(v, "payback", () -> {
            StockDashboardView.PaybackSummary p = paybackService.summary(batches, itemById, currency, from, to, today);
            v.setPayback(p);
            if (p.getWontPayBack() > 0) {
                List<StockDashboardView.PaybackRow> bad = p.getRows().stream()
                        .filter(r -> "WONT_PAY_BACK".equals(r.getPayback().getStatus())).toList();
                BigDecimal short_ = bad.stream().map(r -> nz(r.getPayback().getShortfall())).reduce(BigDecimal.ZERO, BigDecimal::add);
                String worst = bad.isEmpty() ? "" : " Worst: " + bad.get(0).getItemTitle() + " (delivery #" + bad.get(0).getBatchNumber() + ").";
                v.getAttention().add(new Attention("payback", "warn",
                        p.getWontPayBack() + " deliver" + (p.getWontPayBack() == 1 ? "y" : "ies") + " won't pay back at today's prices",
                        "Even if the rest sells like the units so far, about " + org.example.Service.dashboard.OrdersDashboardCalc.fmtPublic(money(short_), currency)
                                + " of what you paid won't come back." + worst + " Raise the price or sell through other channels.",
                        p.getWontPayBack(), money(short_)));
            }
        });
        return v;
    }

    private static void safe(StockDashboardView v, String what, Runnable part) {
        try {
            part.run();
        } catch (Exception ex) {
            LOG.warn("Dashboard part '{}' failed for client {}", what, v.getClientId(), ex);
            v.getWarnings().add("The " + what + " couldn't be worked out right now. The rest of the dashboard is up to date.");
        }
    }

    // ================================================================ phase 2

    static final int MATRIX_MIN_ITEMS = 3;

    private static StockDashboardView.HealthMatrix matrix(java.util.Collection<ItemPerformance> perf, long days,
                                                         Map<String, Integer> stockByItem, Map<String, Item> itemById,
                                                         List<SalesOrder> current) {
        StockDashboardView.HealthMatrix m = new StockDashboardView.HealthMatrix();
        m.setMinItems(MATRIX_MIN_ITEMS);
        List<ItemPerformance> sold = perf.stream().filter(p -> p.getUnits() > 0).toList();
        BigDecimal daysBd = BigDecimal.valueOf(Math.max(1, days));
        Map<String, BigDecimal> pace = new HashMap<>();
        sold.forEach(p -> pace.put(p.getItemId(), BigDecimal.valueOf(p.getUnits()).divide(daysBd, 4, RoundingMode.HALF_UP)));
        m.setPaceSplit(scale2(DashboardMath.median(new ArrayList<>(pace.values()))));
        m.setMarginSplit(scale1(DashboardMath.median(sold.stream().map(ItemPerformance::getMargin).toList())));
        for (ItemPerformance p : sold) {
            StockDashboardView.MatrixPoint pt = new StockDashboardView.MatrixPoint();
            pt.setItemId(p.getItemId());
            pt.setItemTitle(p.getItemTitle());
            pt.setItemNumber(p.getItemNumber());
            pt.setPace(scale2(pace.get(p.getItemId())));
            pt.setMargin(p.getMargin());
            pt.setRoi(p.getRoi());
            pt.setRevenue(p.getRevenue());
            pt.setProfit(p.getProfit());
            pt.setUnits(p.getUnits());
            pt.setAbc(p.getAbc());
            DashboardMath.Quadrant q = DashboardMath.quadrant(pace.get(p.getItemId()), p.getMargin(), m.getPaceSplit(), m.getMarginSplit());
            pt.setQuadrant(q.name());
            switch (q) {
                case STAR -> m.setStars(m.getStars() + 1);
                case VOLUME -> m.setVolume(m.getVolume() + 1);
                case NICHE -> m.setNiche(m.getNiche() + 1);
                case PROBLEM -> m.setProblem(m.getProblem() + 1);
            }
            m.getPoints().add(pt);
        }
        java.util.Set<String> soldIds = sold.stream().map(ItemPerformance::getItemId).collect(Collectors.toSet());
        List<String> idle = stockByItem.entrySet().stream()
                .filter(e -> e.getValue() > 0 && !soldIds.contains(e.getKey()))
                .map(e -> itemById.containsKey(e.getKey()) ? itemById.get(e.getKey()).getItemTitle() : null)
                .filter(Objects::nonNull).sorted().toList();
        m.setNotSelling(idle.size());
        m.setNotSellingTitles(idle.stream().limit(5).toList());
        return m;
    }

    private static StockDashboardView.Runway runway(ReorderReportView report, List<PurchaseOrder> pos,
                                                    Map<String, DashboardMath.Abc> abc, LocalDate today, String currency) {
        // Earliest expected arrival (and units) of open purchases, per item.
        Map<String, LocalDate> nextDate = new HashMap<>();
        Map<String, Boolean> undated = new HashMap<>();
        for (PurchaseOrder po : pos) {
            if (po.getStatus() == null || !po.getStatus().isOpen() || po.getLines() == null) {
                continue;
            }
            for (PurchaseOrderLine l : po.getLines()) {
                if (l.getItemId() == null) {
                    continue;
                }
                if (po.getExpectedDate() == null) {
                    undated.put(l.getItemId(), true);
                } else {
                    nextDate.merge(l.getItemId(), po.getExpectedDate(), (a, b) -> a.isBefore(b) ? a : b);
                }
            }
        }
        StockDashboardView.Runway r = new StockDashboardView.Runway();
        r.setToday(today);
        for (ReorderItemView i : report.getItems()) {
            // Only items that sell (or have sales waiting) have a runway.
            if (i.getStatus() == ReorderStatus.EXCLUDED || i.getStatus() == ReorderStatus.NO_SALES && i.getBackordered() == 0) {
                continue;
            }
            if (!currency.equalsIgnoreCase(Objects.toString(i.getCurrency(), currency))) {
                continue;
            }
            StockDashboardView.RunwayItem ri = new StockDashboardView.RunwayItem();
            ri.setItemId(i.getItemId());
            ri.setItemTitle(i.getItemTitle());
            ri.setItemNumber(i.getItemNumber());
            ri.setStatus(i.getStatus().name());
            ri.setDailyRate(i.getDailyRate());
            ri.setStock(i.getStock());
            ri.setBackordered(i.getBackordered());
            int daysLeft = i.getDaysOfStockLeft() == null ? 0 : i.getDaysOfStockLeft();
            ri.setDaysLeft(daysLeft);
            ri.setRunOutDate(i.getRunOutDate() != null ? i.getRunOutDate() : today);
            ri.setIncomingQty(i.getIncoming() > 0 ? i.getIncoming() : null);
            ri.setNextDelivery(nextDate.get(i.getItemId()));
            ri.setDeliveryWithoutDate(Boolean.TRUE.equals(undated.get(i.getItemId())) && ri.getNextDelivery() == null);
            ri.setSuggestedQty(i.getSuggestedQty() > 0 ? i.getSuggestedQty() : null);
            ri.setAbc(abc.getOrDefault(i.getItemId(), DashboardMath.Abc.C).name());
            if (i.getIncoming() <= 0) {
                ri.setGapDays(null); // nothing on order
            } else if (ri.getNextDelivery() == null) {
                ri.setGapDays(null); // on order, no date given
            } else {
                long gap = ChronoUnit.DAYS.between(ri.getRunOutDate(), ri.getNextDelivery());
                ri.setGapDays((int) Math.max(0, gap));
            }
            boolean gapNow = i.getIncoming() <= 0 && (i.getStatus() == ReorderStatus.ORDER_NOW)
                    || (ri.getGapDays() != null && ri.getGapDays() > 0);
            if (gapNow) {
                r.setGaps(r.getGaps() + 1);
            }
            r.getItems().add(ri);
        }
        r.getItems().sort(Comparator.comparing(StockDashboardView.RunwayItem::getRunOutDate)
                .thenComparing(StockDashboardView.RunwayItem::getItemTitle, Comparator.nullsLast(Comparator.naturalOrder())));
        if (r.getItems().size() > 15) {
            r.setItems(new ArrayList<>(r.getItems().subList(0, 15)));
        }
        return r;
    }

    private static List<StockDashboardView.CostTrend> costTrends(List<StockBatch> batches, Map<String, Item> itemById) {
        Map<String, List<StockBatch>> byItem = batches.stream()
                .filter(b -> nz(b.getQtyPurchased()) > 0)
                .collect(Collectors.groupingBy(StockBatch::getItemId));
        List<StockDashboardView.CostTrend> out = new ArrayList<>();
        for (Map.Entry<String, List<StockBatch>> e : byItem.entrySet()) {
            List<StockBatch> list = e.getValue().stream()
                    .sorted(Comparator.comparing(StockBatch::getPurchaseDate, Comparator.nullsFirst(Comparator.naturalOrder()))
                            .thenComparing(StockBatch::getBatchNumber, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .toList();
            if (list.size() < 2) {
                continue; // a trend needs at least two deliveries
            }
            Item it = itemById.get(e.getKey());
            StockDashboardView.CostTrend t = new StockDashboardView.CostTrend();
            t.setItemId(e.getKey());
            t.setItemTitle(it == null ? "(deleted item)" : it.getItemTitle());
            t.setItemNumber(it == null ? "" : it.getItemNumber());
            t.setDeliveries(list.size());
            List<StockBatch> shown = list.size() > 8 ? list.subList(list.size() - 8, list.size()) : list;
            for (StockBatch b : shown) {
                t.getPoints().add(new StockDashboardView.CostPoint(b.getPurchaseDate(), nz(b.getBatchNumber()),
                        nz(b.getQtyPurchased()), b.landedUnitCost().setScale(2, RoundingMode.HALF_UP)));
            }
            BigDecimal first = list.get(0).landedUnitCost();
            BigDecimal prev = list.get(list.size() - 2).landedUnitCost();
            BigDecimal last = list.get(list.size() - 1).landedUnitCost();
            t.setFirstCost(first.setScale(2, RoundingMode.HALF_UP));
            t.setPreviousCost(prev.setScale(2, RoundingMode.HALF_UP));
            t.setLatestCost(last.setScale(2, RoundingMode.HALF_UP));
            t.setLatestChangePct(DashboardMath.changePct(last, prev));
            t.setTotalChangePct(DashboardMath.changePct(last, first));
            t.setDirection(DashboardMath.costDirection(prev, last));
            out.add(t);
        }
        // Rising costs first, then the biggest moves.
        out.sort(Comparator.comparingInt((StockDashboardView.CostTrend t) -> "UP".equals(t.getDirection()) ? 0 : "DOWN".equals(t.getDirection()) ? 1 : 2)
                .thenComparing(t -> t.getLatestChangePct() == null ? BigDecimal.ZERO : t.getLatestChangePct().abs(), Comparator.reverseOrder()));
        return out.size() > 10 ? new ArrayList<>(out.subList(0, 10)) : out;
    }

    static final int SUPPLIER_WINDOW_DAYS = 365;

    private static StockDashboardView.SupplierScorecard suppliers(List<PurchaseOrder> pos, LocalDate today, String currency) {
        StockDashboardView.SupplierScorecard sc = new StockDashboardView.SupplierScorecard();
        LocalDate from = today.minusDays(SUPPLIER_WINDOW_DAYS - 1L);
        sc.setWindowFrom(from);
        sc.setWindowTo(today);
        Map<String, StockDashboardView.SupplierRow> rows = new LinkedHashMap<>();
        Map<String, List<Long>> lateDays = new HashMap<>();
        Map<String, List<Long>> leadDays = new HashMap<>();
        Map<String, int[]> onTime = new HashMap<>(); // [on time, with an expected date]
        for (PurchaseOrder po : pos) {
            if (po.getStatus() == null || po.getStatus() == PurchaseOrderStatus.CANCELLED
                    || po.getOrderDate() == null || po.getOrderDate().isBefore(from)) {
                continue;
            }
            String name = StringUtils.isNullOrEmpty(po.getSupplierName()) || po.getSupplierName().isBlank()
                    ? "No supplier set" : po.getSupplierName().trim();
            String key = name.toLowerCase(java.util.Locale.ROOT);
            StockDashboardView.SupplierRow row = rows.computeIfAbsent(key, k -> {
                StockDashboardView.SupplierRow n = new StockDashboardView.SupplierRow();
                n.setSupplier(name);
                return n;
            });
            row.setPurchases(row.getPurchases() + 1);
            String pc = StringUtils.isNullOrEmpty(po.getCurrencyType()) ? currency : po.getCurrencyType();
            boolean sameCurrency = currency.equalsIgnoreCase(pc);
            PurchaseOrderView pv = PurchaseOrderView.of(po, Map.of(), today);
            if (sameCurrency) {
                row.setSpend(row.getSpend().add(nz(pv.getGrandTotal())));
            }
            if (po.getStatus() == PurchaseOrderStatus.RECEIVED) {
                row.setReceived(row.getReceived() + 1);
                row.setUnitsOrdered(row.getUnitsOrdered() + pv.getTotalOrdered());
                int arrived = pv.getTotalReceived() + pv.getTotalDamagedSellable() + pv.getTotalDamaged();
                row.setUnitsArrived(row.getUnitsArrived() + arrived);
                row.setDamaged(row.getDamaged() + pv.getTotalDamagedSellable() + pv.getTotalDamaged());
                row.setMissing(row.getMissing() + pv.getTotalShort());
                if (po.getReceivedDate() != null) {
                    leadDays.computeIfAbsent(key, k -> new ArrayList<>())
                            .add(Math.max(0, ChronoUnit.DAYS.between(po.getOrderDate(), po.getReceivedDate())));
                    if (po.getExpectedDate() != null) {
                        int[] ot = onTime.computeIfAbsent(key, k -> new int[2]);
                        ot[1]++;
                        long late = ChronoUnit.DAYS.between(po.getExpectedDate(), po.getReceivedDate());
                        if (late <= 0) {
                            ot[0]++;
                        } else {
                            lateDays.computeIfAbsent(key, k -> new ArrayList<>()).add(late);
                        }
                    }
                }
            } else if (po.getStatus().isOpen()) {
                row.setOpen(row.getOpen() + 1);
                if (po.getExpectedDate() != null && po.getExpectedDate().isBefore(today)) {
                    row.setLateNow(row.getLateNow() + 1);
                }
            }
        }
        for (Map.Entry<String, StockDashboardView.SupplierRow> e : rows.entrySet()) {
            StockDashboardView.SupplierRow row = e.getValue();
            row.setSpend(money(row.getSpend()));
            row.setDamagedPct(DashboardMath.pct(row.getDamaged(), row.getUnitsArrived()));
            row.setMissingPct(DashboardMath.pct(row.getMissing(), row.getUnitsOrdered()));
            int[] ot = onTime.get(e.getKey());
            row.setOnTimePct(ot == null || ot[1] == 0 ? null : (int) Math.round(ot[0] * 100.0 / ot[1]));
            row.setAvgDaysLate(avg(lateDays.get(e.getKey())));
            row.setAvgLeadDays(avg(leadDays.get(e.getKey())));
            row.setFlags(DashboardMath.supplierFlags(row.getOnTimePct(), row.getDamagedPct(), row.getMissingPct(),
                    row.getLateNow(), row.getReceived()));
        }
        sc.setRows(rows.values().stream().sorted(Comparator.comparing(StockDashboardView.SupplierRow::getSpend).reversed()).toList());
        return sc;
    }

    private StockDashboardView.MoneyLeaks leaks(Client client, LocalDate from, LocalDate to, List<PurchaseOrder> pos,
                                                List<SalesOrder> current, String currency, LocalDate today) {
        StockDashboardView.MoneyLeaks m = new StockDashboardView.MoneyLeaks();
        // Damaged (written off) and missing units on purchases received in the period.
        BigDecimal wo = BigDecimal.ZERO, ms = BigDecimal.ZERO;
        int woUnits = 0, msUnits = 0, woPos = 0, msPos = 0;
        for (PurchaseOrder po : pos) {
            if (po.getStatus() != PurchaseOrderStatus.RECEIVED || po.getReceivedDate() == null
                    || po.getReceivedDate().isBefore(from) || po.getReceivedDate().isAfter(to)) {
                continue;
            }
            String pc = StringUtils.isNullOrEmpty(po.getCurrencyType()) ? currency : po.getCurrencyType();
            if (!currency.equalsIgnoreCase(pc)) {
                continue;
            }
            PurchaseOrderView pv = PurchaseOrderView.of(po, Map.of(), today);
            if (pv.getTotalDamaged() > 0) {
                woPos++;
                woUnits += pv.getTotalDamaged();
                wo = wo.add(nz(pv.getDamagedValue()));
            }
            if (pv.getTotalShort() > 0) {
                msPos++;
                msUnits += pv.getTotalShort();
                ms = ms.add(nz(pv.getShortValue()));
            }
        }
        m.setWrittenOff(new StockDashboardView.Leak(woPos, woUnits, money(wo),
                woUnits == 0 ? "No damaged units written off" : woUnits + " damaged unit(s) on " + woPos + " purchase(s)"));
        m.setMissing(new StockDashboardView.Leak(msPos, msUnits, money(ms),
                msUnits == 0 ? "Nothing missing from deliveries" : msUnits + " unit(s) never arrived on " + msPos + " purchase(s)"));

        // Refunds (full and partial) given in the period, by refund date: money back to buyers plus return labels.
        BigDecimal refunded = BigDecimal.ZERO;
        int refunds = 0, refundUnits = 0, partial = 0;
        for (SalesOrder o : orderRepository.findByClientIdAndRefundIsNotNull(client.getId())) {
            String oc = StringUtils.isNullOrEmpty(o.getCurrencyType()) ? currency : o.getCurrencyType();
            LocalDate on = o.getRefund().getRefundDate() != null ? o.getRefund().getRefundDate() : closedOn(o);
            if (on == null || on.isBefore(from) || on.isAfter(to) || !currency.equalsIgnoreCase(oc)) {
                continue;
            }
            refunds++;
            if (o.getRefund().getType() == org.example.enums.RefundType.PARTIAL) {
                partial++;
            }
            refundUnits += o.getRefund().isItemReturned() ? nz(o.getRefund().getQtyReturned()) : 0;
            refunded = refunded.add(o.refundOutlay());
        }
        m.setRefunds(new StockDashboardView.Leak(refunds, refundUnits, money(refunded),
                refunds == 0 ? "No refunds"
                        : refunds + " refund(s)" + (partial > 0 ? " (" + partial + " partial)" : "")
                          + (refundUnits > 0 ? ", " + refundUnits + " unit(s) returned" : "") + " · incl. return labels"));
        int cancelled = 0;
        for (SalesOrder o : orderRepository.findByClientIdAndStatusIn(client.getId(), java.util.EnumSet.of(org.example.enums.OrderStatus.CANCELLED))) {
            String oc = StringUtils.isNullOrEmpty(o.getCurrencyType()) ? currency : o.getCurrencyType();
            LocalDate closed = closedOn(o);
            if (closed != null && !closed.isBefore(from) && !closed.isAfter(to) && currency.equalsIgnoreCase(oc)) {
                cancelled++;
            }
        }
        m.setCancelledOrders(cancelled);

        // Refunded orders are already counted above; counting their loss again would double it.
        List<SalesOrder> lossOrders = current.stream()
                .filter(o -> o.getRefund() == null && o.getNetProfit() != null && o.getNetProfit().signum() < 0).toList();
        BigDecimal lost = lossOrders.stream().map(SalesOrder::getNetProfit).reduce(BigDecimal.ZERO, BigDecimal::add).abs();
        m.setLosses(new StockDashboardView.Leak(lossOrders.size(), lossOrders.stream().mapToInt(o -> nz(o.getQuantity())).sum(),
                money(lost), lossOrders.isEmpty() ? "No orders sold at a loss" : lossOrders.size() + " order(s) sold below cost"));
        m.setTotal(money(wo.add(ms).add(refunded).add(lost)));
        return m;
    }

    /** When an order was cancelled or refunded (last status change), falling back to its last update. */
    private static LocalDate closedOn(SalesOrder o) {
        if (o.getStatusHistory() != null) {
            for (int i = o.getStatusHistory().size() - 1; i >= 0; i--) {
                var h = o.getStatusHistory().get(i);
                if (h.getStatus() == o.getStatus() && h.getChangedAt() != null) {
                    return h.getChangedAt().toLocalDate();
                }
            }
        }
        return o.getUpdatedDate() != null ? o.getUpdatedDate().toLocalDate() : null;
    }

    private static BigDecimal avg(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return BigDecimal.valueOf(values.stream().mapToLong(Long::longValue).average().orElse(0)).setScale(1, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale2(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale1(BigDecimal v) {
        return v == null ? null : v.setScale(1, RoundingMode.HALF_UP);
    }

    // ================================================================ parts

    private void fillAging(StockDashboardView v, List<StockBatch> batches, Map<String, Item> itemById,
                           Map<String, DashboardMath.Abc> abc, List<SalesOrder> orders, LocalDate today) {
        int bands = DashboardMath.AGE_BANDS.size();
        int[] units = new int[bands];
        BigDecimal[] value = new BigDecimal[bands];
        java.util.List<java.util.Set<String>> itemsIn = new ArrayList<>();
        for (int i = 0; i < bands; i++) {
            value[i] = BigDecimal.ZERO;
            itemsIn.add(new java.util.HashSet<>());
        }
        Map<String, SlowItem> slow = new LinkedHashMap<>();
        for (StockBatch b : batches) {
            int left = nz(b.getQtyRemaining());
            if (left <= 0) {
                continue;
            }
            LocalDate received = b.getPurchaseDate() != null ? b.getPurchaseDate()
                    : b.getCreatedDate() != null ? b.getCreatedDate().toLocalDate() : today;
            long age = Math.max(0, ChronoUnit.DAYS.between(received, today));
            BigDecimal val = b.landedUnitCost().multiply(BigDecimal.valueOf(left));
            int idx = DashboardMath.bandIndex(age);
            units[idx] += left;
            value[idx] = value[idx].add(val);
            itemsIn.get(idx).add(b.getItemId());
            if (age > DashboardMath.SLOW_DAYS) {
                SlowItem s = slow.computeIfAbsent(b.getItemId(), id -> {
                    SlowItem n = new SlowItem();
                    Item it = itemById.get(id);
                    n.setItemId(id);
                    n.setItemTitle(it == null ? "(deleted item)" : it.getItemTitle());
                    n.setItemNumber(it == null ? "" : it.getItemNumber());
                    n.setValue(BigDecimal.ZERO);
                    n.setAbc(abc.getOrDefault(id, DashboardMath.Abc.C).name());
                    return n;
                });
                s.setUnits(s.getUnits() + left);
                s.setValue(s.getValue().add(val));
                s.setOldestDays((int) Math.max(s.getOldestDays(), age));
            }
        }
        for (int i = 0; i < bands; i++) {
            DashboardMath.Band band = DashboardMath.AGE_BANDS.get(i);
            v.getAging().add(new AgeBucket(band.label(), band.minDays(), band.maxDays(), units[i], money(value[i]), itemsIn.get(i).size()));
        }
        Map<String, LocalDate> lastSale = new HashMap<>();
        for (SalesOrder o : orders) {
            if (o.getItemId() != null) {
                lastSale.merge(o.getItemId(), o.getOrderDate().toLocalDate(), (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        slow.values().forEach(s -> {
            s.setValue(money(s.getValue()));
            s.setLastSaleDate(lastSale.get(s.getItemId()));
        });
        v.setSlowItems(slow.values().stream()
                .sorted(Comparator.comparing(SlowItem::getValue).reversed())
                .limit(10).toList());
    }

    private void buildAttention(StockDashboardView v, List<ReorderItemView> reorderNow, List<PurchaseOrder> late,
                                List<SalesOrder> current, List<PurchaseOrder> pos, LocalDate today, String currency) {
        List<Attention> list = v.getAttention();
        if (!reorderNow.isEmpty()) {
            list.add(new Attention("reorder-now", "danger",
                    reorderNow.size() + " item(s) will run out before a new delivery",
                    names(reorderNow.stream().map(ReorderItemView::getItemTitle).toList()), reorderNow.size(), null));
        }
        if (!late.isEmpty()) {
            String detail = late.stream().limit(3).map(p -> p.getCode()
                    + (StringUtils.isNullOrEmpty(p.getSupplierName()) ? "" : " (" + p.getSupplierName() + ")")
                    + ", " + ChronoUnit.DAYS.between(p.getExpectedDate(), today) + " day(s) late").collect(Collectors.joining(" · "));
            list.add(new Attention("late-purchases", "warn", late.size() + " purchase(s) are late", detail, late.size(), null));
        }
        List<SalesOrder> waiting = orderRepository.findByClientIdAndShortageQtyGreaterThanAndStatusNotIn(
                v.getClientId(), 0, StockLedger.TERMINAL);
        int waitingUnits = waiting.stream().mapToInt(o -> nz(o.getShortageQty())).sum();
        v.setWaitingUnits(waitingUnits);
        if (waitingUnits > 0) {
            list.add(new Attention("waiting", "violet", waitingUnits + " unit(s) sold, waiting for stock",
                    "On " + waiting.size() + " order(s). Filled automatically when a purchase is received.", waiting.size(), null));
        }
        List<SalesOrder> losses = current.stream().filter(o -> o.getNetProfit() != null && o.getNetProfit().signum() < 0).toList();
        if (!losses.isEmpty()) {
            BigDecimal lost = losses.stream().map(SalesOrder::getNetProfit).reduce(BigDecimal.ZERO, BigDecimal::add).abs();
            list.add(new Attention("losses", "danger", losses.size() + " order(s) sold at a loss",
                    names(losses.stream().map(SalesOrder::getItemTitle).distinct().toList()) + " · check prices and fees",
                    losses.size(), money(lost)));
        }
        BigDecimal slowValue = v.getAging().stream().filter(a -> a.getMinDays() > DashboardMath.SLOW_DAYS)
                .map(AgeBucket::getValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        int slowItems = v.getSlowItems().size();
        if (slowValue.signum() > 0) {
            list.add(new Attention("slow-stock", "warn", "Stock unsold for over " + DashboardMath.SLOW_DAYS + " days",
                    names(v.getSlowItems().stream().map(SlowItem::getItemTitle).toList()) + " · consider a discount",
                    slowItems, money(slowValue)));
        }
        BigDecimal claim = BigDecimal.ZERO;
        int claimUnits = 0;
        for (PurchaseOrder po : pos) {
            if (po.getStatus() != PurchaseOrderStatus.RECEIVED || po.getReceivedDate() == null
                    || po.getReceivedDate().isBefore(today.minusDays(CLAIM_DAYS))) {
                continue;
            }
            String pc = StringUtils.isNullOrEmpty(po.getCurrencyType()) ? currency : po.getCurrencyType();
            if (!currency.equalsIgnoreCase(pc)) {
                continue;
            }
            PurchaseOrderView pv = PurchaseOrderView.of(po, Map.of(), today);
            claim = claim.add(nz(pv.getDamagedValue())).add(nz(pv.getShortValue()));
            claimUnits += pv.getTotalDamaged() + pv.getTotalShort();
        }
        if (claimUnits > 0) {
            list.add(new Attention("claims", "info", claimUnits + " unit(s) arrived damaged or missing",
                    "From purchases received in the last " + CLAIM_DAYS + " days · worth raising with suppliers", claimUnits, money(claim)));
        }
        if (v.getOrderSoon() > 0) {
            list.add(new Attention("reorder-soon", "info", v.getOrderSoon() + " item(s) to reorder soon",
                    "Below their reorder point; order within the next few days", v.getOrderSoon(), null));
        }
        // Most urgent first; the order above is kept within the same severity.
        List<String> rank = List.of("danger", "warn", "violet", "info");
        list.sort(Comparator.comparingInt(a -> rank.indexOf(a.getSeverity())));
    }

    private static StockDashboardView.AbcSummary abcSummary(Map<String, DashboardMath.Abc> abc, Map<String, BigDecimal> profit,
                                                           Map<String, Item> itemById, LocalDate from, LocalDate to) {
        StockDashboardView.AbcSummary s = new StockDashboardView.AbcSummary();
        s.setWindowFrom(from);
        s.setWindowTo(to);
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal aTotal = BigDecimal.ZERO;
        for (Map.Entry<String, DashboardMath.Abc> e : abc.entrySet()) {
            s.getClasses().put(e.getKey(), e.getValue().name());
            BigDecimal p = profit.getOrDefault(e.getKey(), BigDecimal.ZERO);
            if (p.signum() > 0) {
                total = total.add(p);
            }
            switch (e.getValue()) {
                case A -> {
                    s.setA(s.getA() + 1);
                    aTotal = aTotal.add(p.max(BigDecimal.ZERO));
                    Item it = itemById.get(e.getKey());
                    if (it != null && s.getAItemTitles().size() < 5) {
                        s.getAItemTitles().add(it.getItemTitle());
                    }
                }
                case B -> s.setB(s.getB() + 1);
                case C -> s.setC(s.getC() + 1);
            }
        }
        // Items that never sold in the window are C too.
        for (String id : itemById.keySet()) {
            if (!abc.containsKey(id)) {
                s.getClasses().put(id, "C");
                s.setC(s.getC() + 1);
            }
        }
        s.setAProfitShare(total.signum() > 0 ? aTotal.multiply(BigDecimal.valueOf(100)).divide(total, 0, RoundingMode.HALF_UP) : null);
        return s;
    }

    /**
     * Stock (value, and units into {@code unitsOut}) at the end of a past day, worked back from today:
     * now + units sold after that day - units received after that day.
     */
    private static BigDecimal stockAt(LocalDate day, List<StockBatch> batches, List<SalesOrder> orders,
                                      int unitsNow, BigDecimal valueNow, int[] unitsOut) {
        BigDecimal value = valueNow;
        int units = unitsNow;
        for (SalesOrder o : orders) {
            if (!o.getOrderDate().toLocalDate().isAfter(day) || o.getAllocations() == null) {
                continue;
            }
            for (BatchAllocation a : o.getAllocations()) {
                int q = nz(a.getQty());
                units += q;
                value = value.add(nz(a.getUnitCost()).multiply(BigDecimal.valueOf(q)));
            }
        }
        for (StockBatch b : batches) {
            if (b.getPurchaseDate() != null && b.getPurchaseDate().isAfter(day)) {
                int q = nz(b.getQtyPurchased());
                units -= q;
                value = value.subtract(b.landedUnitCost().multiply(BigDecimal.valueOf(q)));
            }
        }
        unitsOut[0] = Math.max(0, units);
        return money(value.max(BigDecimal.ZERO));
    }

    /**
     * @param refunded closed refunds sold in the same window: they don't count as orders or units sold, but what
     *                 was kept, what was lost and the return costs still belong in revenue and profit. Also the
     *                 cancelled orders with a kept loss: no revenue, the loss comes off the profit.
     */
    private static Kpis kpis(List<SalesOrder> orders, List<SalesOrder> refunded) {
        Kpis k = kpis(orders);
        if (refunded == null || refunded.isEmpty()) {
            return k;
        }
        BigDecimal revenue = k.getRevenue(), cogs = k.getCogs(), profit = k.getProfit(), roiCost = k.getRoiCost();
        for (SalesOrder o : refunded) {
            roiCost = roiCost.add(roiCostOf(o));
            profit = profit.add(profitOf(o));
            if (o.getStatus() == org.example.enums.OrderStatus.CANCELLED) {
                continue;
            }
            revenue = revenue.add(o.netRevenue());
            cogs = cogs.add(nz(o.getCostOfGoods()));
        }
        k.setRevenue(money(revenue));
        k.setCogs(money(cogs));
        k.setProfit(money(profit));
        k.setGrossProfit(money(k.getRevenue().subtract(k.getCogs())));
        k.setMargin(pct(k.getProfit(), k.getRevenue()));
        k.setRoiCost(money(roiCost));
        k.setRoi(pct(k.getProfit(), k.getRoiCost()));
        return k;
    }

    private static Kpis kpis(List<SalesOrder> orders) {
        Kpis k = new Kpis();
        for (SalesOrder o : orders) {
            k.setRevenue(k.getRevenue().add(o.netRevenue()));
            k.setCogs(k.getCogs().add(nz(o.getCostOfGoods())));
            k.setProfit(k.getProfit().add(profitOf(o)));
            k.setRoiCost(k.getRoiCost().add(roiCostOf(o)));
            k.setOrders(k.getOrders() + 1);
            k.setUnits(k.getUnits() + nz(o.getQuantity()));
            if (o.isProfitEstimated()) {
                k.setProfitEstimated(true);
            }
        }
        k.setRevenue(money(k.getRevenue()));
        k.setCogs(money(k.getCogs()));
        k.setProfit(money(k.getProfit()));
        k.setGrossProfit(money(k.getRevenue().subtract(k.getCogs())));
        k.setMargin(pct(k.getProfit(), k.getRevenue()));
        k.setRoiCost(money(k.getRoiCost()));
        k.setRoi(pct(k.getProfit(), k.getRoiCost()));
        return k;
    }

    /** Everything an order cost, for ROI: what was kept from the buyer minus the profit (never below zero). */
    static BigDecimal roiCostOf(SalesOrder o) {
        if (o.getStatus() == org.example.enums.OrderStatus.CANCELLED) {
            return org.example.Service.dashboard.OrdersDashboardCalc.cancelledLoss(o);
        }
        return o.netRevenue().subtract(profitOf(o)).max(BigDecimal.ZERO);
    }

    /** The client's formula result; if it couldn't be worked out, sale - fees - shipping - stock cost. */
    static BigDecimal profitOf(SalesOrder o) {
        if (o.getStatus() == org.example.enums.OrderStatus.CANCELLED) {
            return org.example.Service.dashboard.OrdersDashboardCalc.cancelledLoss(o).negate();
        }
        if (o.getNetProfit() != null) {
            return o.getNetProfit();
        }
        return nz(o.getSalePrice()).subtract(nz(o.getEbayFees())).subtract(nz(o.getShippingCost())).subtract(nz(o.getCostOfGoods()));
    }

    private static boolean in(SalesOrder o, LocalDate from, LocalDate to) {
        LocalDate d = o.getOrderDate().toLocalDate();
        return !d.isBefore(from) && !d.isAfter(to);
    }

    private static String names(List<String> titles) {
        List<String> clean = titles.stream().filter(Objects::nonNull).toList();
        String shown = clean.stream().limit(3).collect(Collectors.joining(", "));
        return clean.size() > 3 ? shown + " +" + (clean.size() - 3) + " more" : shown;
    }

    private static BigDecimal pct(BigDecimal part, BigDecimal whole) {
        if (whole == null || whole.signum() == 0 || part == null) {
            return null;
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal v) {
        return (v == null ? BigDecimal.ZERO : v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
