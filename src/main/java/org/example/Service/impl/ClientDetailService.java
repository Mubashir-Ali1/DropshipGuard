package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.dashboard.ClientRoiCalc;
import org.example.Service.dashboard.DashboardMath;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.Service.dropship.DropshipProfitMath;
import org.example.Service.stock.StockSnapshotService;
import org.example.Util.StringUtils;
import org.example.bean.response.ClientDetailView;
import org.example.bean.response.ClientDetailView.AttentionItem;
import org.example.bean.response.ClientDetailView.Part;
import org.example.bean.response.ClientDetailView.Point;
import org.example.bean.response.ClientDetailView.Product;
import org.example.bean.response.ClientDetailView.RecentOrder;
import org.example.bean.response.ClientsOverviewView;
import org.example.bean.response.StockDashboardView;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.entity.Client;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProduct;
import org.example.entity.DropshipProfitRules;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.repository.ClientRepository;
import org.example.repository.SalesOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The client detail page: one client, one period, stock and dropshipping side by side and together.
 * Stock figures come from the stock dashboard calculation and dropshipping figures use the client's saved
 * dropshipping formula, so every number matches the Stock and Dropshipping pages and the All clients card.
 */
@Service
@RequiredArgsConstructor
public class ClientDetailService {

    private static final Logger LOG = LoggerFactory.getLogger(ClientDetailService.class);
    static final int RECENT = 20;
    static final int TOP = 8;
    static final int LOSERS = 5;
    /** An undispatched dropshipping order older than this many days needs a look. */
    static final int OPEN_ORDER_LATE_DAYS = 3;
    private static final BigDecimal LOSS = new BigDecimal("-0.004");

    private final ClientRepository clientRepository;
    private final SalesOrderRepository orderRepository;
    private final StockDashboardServiceImpl stockDashboard;
    private final MongoTemplate mongo;

    public CommonView getDetail(String zone, String clientId, LocalDate fromParam, LocalDate toParam) {
        if (StringUtils.isNullOrEmpty(clientId)) {
            throw BusinessException.badRequest("Choose a client first");
        }
        Client client = clientRepository.findById(clientId.trim())
                .orElseThrow(() -> BusinessException.notFound("This client doesn't exist any more. It may have been deleted."));
        ZoneId zoneId = StockDashboardServiceImpl.zoneOf(zone);
        LocalDate today = LocalDate.now(zoneId);
        LocalDate[] period = StockDashboardServiceImpl.period(fromParam, toParam, today);
        LocalDate from = period[0];
        LocalDate to = period[1];
        long days = DashboardMath.days(from, to);
        String currency = StockSnapshotService.currencyOf(client);

        ClientDetailView d = new ClientDetailView();
        d.setClientId(client.getId());
        d.setClientName(StringUtils.isNullOrEmpty(client.getClientName()) ? "(unnamed client)" : client.getClientName());
        d.setEmail(client.getClientEmail());
        d.setPhone(client.getClientPhone());
        d.setCountry(client.getClientCountry());
        d.setCity(client.getClientCity());
        d.setCurrency(currency);
        d.setVaSharePct(StockDashboardServiceImpl.vaSharePct(client));
        d.setClientSharePct(100 - d.getVaSharePct());
        d.setClientSince(client.getCreatedDate());
        d.setFrom(from);
        d.setTo(to);
        d.setDays(days);
        d.setPreviousTo(from.minusDays(1));
        d.setPreviousFrom(from.minusDays(days));
        DashboardMath.Granularity g = DashboardMath.granularity(days);
        d.setGranularity(g.name());
        d.setGeneratedAt(LocalDateTime.now());

        // ── stock: the stock dashboard's own figures (one client's problem must not hide the dropshipping side) ──
        StockDashboardView v = null;
        try {
            v = stockDashboard.build(client, from, to, days, today);
        } catch (Exception ex) {
            LOG.warn("Client detail: stock figures of client {} failed", client.getId(), ex);
            d.getWarnings().add("Stock figures couldn't be worked out right now, so only dropshipping is shown. Try again in a moment.");
        }
        List<SalesOrder> stockOrders = v == null ? List.of() : stockOrdersOfPeriod(client.getId(), currency, from, to);

        // ── dropshipping ──
        DropshipProfitRules rules = DropshipProfitFormulaService.savedRules(mongo, DropshipProfitFormulaService.Scope.DROPSHIP, client.getId());
        Query anyDrop = new Query(Criteria.where("clientId").is(client.getId()));
        List<DropshipProduct> products = mongo.find(anyDrop, DropshipProduct.class, DropshipDataService.PRODUCTS);
        boolean dropActive = !products.isEmpty() || mongo.exists(anyDrop, DropshipDataService.ORDERS);
        List<DropshipOrder> dropOrders = dropActive ? dropshipOrders(client.getId(), d.getPreviousFrom(), to, zoneId) : List.of();
        List<DropshipOrder> dropNow = new ArrayList<>();
        List<DropshipOrder> dropBefore = new ArrayList<>();
        for (DropshipOrder o : dropOrders) {
            (day(o, zoneId).isBefore(from) ? dropBefore : dropNow).add(o);
        }

        Part stock = stockPart(v);
        Part drop = dropPart(dropActive, dropNow, dropBefore, rules);
        d.setStock(stock);
        d.setDropship(drop);

        // ── the card summary + health (same as All clients) ──
        ClientsOverviewView.ClientHealth h = new ClientsOverviewView.ClientHealth();
        h.setClientId(client.getId());
        h.setClientName(d.getClientName());
        h.setCurrency(currency);
        h.setProfitSharePct(d.getVaSharePct());
        BigDecimal dropPrevCost = BigDecimal.ZERO;
        for (DropshipOrder o : dropBefore) {
            dropPrevCost = dropPrevCost.add(DropshipProfitMath.roiCost(o, rules));
        }
        StockDashboardServiceImpl.DropshipFigures figures = new StockDashboardServiceImpl.DropshipFigures(dropActive, drop.getOrders(),
                drop.getSales(), drop.getProfit(), drop.getLossOrders(), drop.getPreviousSales(), drop.getPreviousProfit(),
                drop.getRoiCost(), money(dropPrevCost));
        BigDecimal ads = ClientRoiCalc.adsCost(client.getMonthlyAdsCost(), from, to);
        BigDecimal prevAds = ClientRoiCalc.adsCost(client.getMonthlyAdsCost(), d.getPreviousFrom(), d.getPreviousTo());
        StockDashboardServiceImpl.fillHealth(h, v != null ? v : emptyStock(), figures, ads, prevAds);
        if (v == null) {
            h.getReasons().add("Stock figures missing");
        }
        d.setSummary(h);

        BigDecimal totalProfit = nz(h.getProfit());
        BigDecimal totalSales = nz(h.getSales());
        // Split of the profit between the two kinds: a kind that lost money counts as 0%, so the two add up to 100%.
        BigDecimal stockPlus = nz(stock.getProfit()).max(BigDecimal.ZERO);
        BigDecimal dropPlus = nz(drop.getProfit()).max(BigDecimal.ZERO);
        stock.setProfitSharePct(share(stockPlus, stockPlus.add(dropPlus)));
        drop.setProfitSharePct(share(dropPlus, stockPlus.add(dropPlus)));
        stock.setSalesSharePct(share(stock.getSales(), totalSales));
        drop.setSalesSharePct(share(drop.getSales(), totalSales));
        int orders = stock.getOrders() + drop.getOrders();
        d.setUnits(stock.getUnits() + drop.getUnits());
        d.setAvgOrderValue(orders > 0 ? money(totalSales.divide(BigDecimal.valueOf(orders), 6, RoundingMode.HALF_UP)) : null);
        d.setAvgProfitPerOrder(orders > 0 ? money(totalProfit.divide(BigDecimal.valueOf(orders), 6, RoundingMode.HALF_UP)) : null);
        BigDecimal perDay = totalProfit.divide(BigDecimal.valueOf(Math.max(1, days)), 6, RoundingMode.HALF_UP);
        d.setProfitPerDay(money(perDay));
        d.setPace30Days(money(perDay.multiply(BigDecimal.valueOf(30))));
        d.setClientShare(totalProfit.signum() > 0 ? money(totalProfit.subtract(nz(h.getVaShare()))) : money(BigDecimal.ZERO));

        // ── chart ──
        Map<LocalDate, StockDashboardView.SeriesPoint> stockByStart = new LinkedHashMap<>();
        if (v != null) {
            v.getSeries().forEach(p -> stockByStart.put(p.getStart(), p));
        }
        for (DashboardMath.Bucket b : DashboardMath.buckets(from, to, g)) {
            BigDecimal ds = BigDecimal.ZERO, dp = BigDecimal.ZERO;
            int dn = 0;
            for (DropshipOrder o : dropNow) {
                if (b.contains(day(o, zoneId))) {
                    ds = ds.add(DropshipProfitMath.sale(o));
                    dp = dp.add(DropshipProfitMath.profit(o, rules));
                    if (!DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
                        dn++;
                    }
                }
            }
            StockDashboardView.SeriesPoint sp = stockByStart.get(b.start());
            d.getSeries().add(new Point(b.start(), b.end(),
                    sp == null ? money(BigDecimal.ZERO) : money(sp.getRevenue()), sp == null ? money(BigDecimal.ZERO) : money(sp.getProfit()),
                    sp == null ? 0 : sp.getOrders(), money(ds), money(dp), dn));
        }

        // ── what needs attention ──
        if (v != null) {
            for (StockDashboardView.Attention a : v.getAttention()) {
                String[] link = stockLink(a.getKey());
                d.getAttention().add(new AttentionItem(a.getKey(), "stock", a.getSeverity(), a.getTitle(), a.getDetail(), a.getCount(), a.getAmount(), link[0], link[1]));
            }
            if (v.getOtherCurrencyItems() > 0 || v.getOtherCurrencyOrders() > 0) {
                d.getWarnings().add(v.getOtherCurrencyItems() + " stock item(s) are priced in another currency than " + currency
                        + ", so they aren't in these totals.");
            }
        }
        DropshipSideResult side = dropActive ? dropshipSide(client.getId(), products, dropNow, rules, zoneId, today, currency) : null;
        if (side != null) {
            d.setDropshipSide(side.side());
            d.getAttention().addAll(side.attention());
        }
        List<String> order = List.of("danger", "warn", "violet", "info");
        d.getAttention().sort(Comparator.comparingInt((AttentionItem a) -> {
            int i = order.indexOf(a.getSeverity());
            return i < 0 ? order.size() : i;
        }));

        // ── products, recent orders, stock side, insights ──
        products(d, stockOrders, dropNow, rules, totalProfit);
        d.setRecentOrders(recentOrders(client.getId(), currency, v != null, dropActive, rules, zoneId));
        if (v != null && v.getItemCount() > 0) {
            d.setStockSide(stockSide(v, h));
        }
        d.setInsights(insights(stockOrders, dropNow, rules, zoneId, today, d));
        try {
            d.setRoi(clientRoi(client, v, h, stock, drop, dropPrevCost, rules, currency, from, to, zoneId, ads, prevAds));
        } catch (Exception ex) {
            LOG.warn("Client detail: ROI of client {} failed", client.getId(), ex);
            d.getWarnings().add("The return on the client's money couldn't be worked out right now. Try again in a moment.");
        }

        String message = !h.isHasStock() && !h.isHasDropshipping() ? "Nothing recorded for this client yet"
                : orders == 0 ? "No orders in this period" : "Client details ready";
        return new CommonView(200, message, d);
    }

    // ================================================================ stock

    private List<SalesOrder> stockOrdersOfPeriod(String clientId, String currency, LocalDate from, LocalDate to) {
        List<SalesOrder> list = new ArrayList<>();
        for (SalesOrder o : orderRepository.findInRange(clientId, from.atStartOfDay(), to.plusDays(1).atStartOfDay(), EnumSet.of(OrderStatus.CANCELLED))) {
            String oc = StringUtils.isNullOrEmpty(o.getCurrencyType()) ? currency : o.getCurrencyType();
            if (o.getOrderDate() != null && currency.equalsIgnoreCase(oc)) {
                list.add(o);
            }
        }
        return list;
    }

    private static Part stockPart(StockDashboardView v) {
        Part p = new Part();
        if (v == null) {
            return p;
        }
        p.setActive(v.getItemCount() > 0);
        StockDashboardView.Kpis c = v.getCurrent();
        StockDashboardView.Kpis b = v.getPrevious();
        p.setOrders(c.getOrders());
        p.setUnits(c.getUnits());
        p.setSales(money(c.getRevenue()));
        p.setProfit(money(c.getProfit()));
        p.setMargin(c.getMargin());
        p.setProfitEstimated(c.isProfitEstimated());
        p.setRoiCost(money(c.getRoiCost()));
        p.setRoi(c.getRoi());
        p.setPreviousSales(money(b.getRevenue()));
        p.setPreviousProfit(money(b.getProfit()));
        p.setSalesChangePct(DashboardMath.changePct(p.getSales(), p.getPreviousSales()));
        p.setProfitChangePct(DashboardMath.changePct(p.getProfit(), p.getPreviousProfit()));
        for (StockDashboardView.Attention a : v.getAttention()) {
            if ("losses".equals(a.getKey())) {
                p.setLossOrders(a.getCount());
                p.setLossAmount(money(a.getAmount()));
            }
        }
        if (v.getLeaks() != null) {
            p.setCancelled(v.getLeaks().getCancelledOrders());
            p.setRefunded(v.getLeaks().getRefunds() == null ? 0 : v.getLeaks().getRefunds().getCount());
        }
        return p;
    }

    private static String[] stockLink(String key) {
        return switch (key == null ? "" : key) {
            case "reorder-now", "reorder-soon" -> new String[]{"/reorder", null};
            case "late-purchases", "claims" -> new String[]{"/stock", "purchases"};
            case "slow-stock" -> new String[]{"/stock", "stock"};
            default -> new String[]{"/stock-orders", null};
        };
    }

    private static ClientDetailView.StockSide stockSide(StockDashboardView v, ClientsOverviewView.ClientHealth h) {
        ClientDetailView.StockSide s = new ClientDetailView.StockSide();
        s.setItems(v.getItemCount());
        s.setStockValue(money(v.getStockValueNow()));
        s.setStockUnits(v.getStockUnitsNow());
        s.setOrderNow(v.getOrderNow());
        s.setOrderSoon(v.getOrderSoon());
        s.setOpenPurchases(v.getOpenPurchases());
        s.setLatePurchases(v.getLatePurchases());
        s.setCashOnTheWay(money(v.getCashOnTheWay()));
        s.setUnitsOnTheWay(v.getUnitsOnTheWay());
        s.setWaitingUnits(v.getWaitingUnits());
        s.setSlowStockValue(h.getSlowStockValue());
        s.setSellThrough(v.getSellThrough());
        s.setDaysOfInventory(v.getDaysOfInventory());
        return s;
    }

    private static StockDashboardView emptyStock() {
        StockDashboardView v = new StockDashboardView();
        v.setCurrent(new StockDashboardView.Kpis());
        v.setPrevious(new StockDashboardView.Kpis());
        v.setStockValueNow(BigDecimal.ZERO);
        return v;
    }

    // ================================================================ ROI

    /**
     * The client's return on their money: the period (stock + dropshipping costs, the profit, the VA's share and what
     * the client keeps), stock money still out today (deliveries not paid back, on the way) and 12 months of ROI.
     */
    private ClientDetailView.ClientRoi clientRoi(Client client, StockDashboardView v, ClientsOverviewView.ClientHealth h, Part stock, Part drop,
                                                 BigDecimal dropPrevCost, DropshipProfitRules rules, String currency, LocalDate from,
                                                 LocalDate to, ZoneId zone, BigDecimal ads, BigDecimal prevAds) {
        ClientDetailView.ClientRoi r = new ClientDetailView.ClientRoi();
        int va = StockDashboardServiceImpl.vaSharePct(client);
        r.setTarget(client.getRoiTarget() == null ? Client.DEFAULT_ROI_TARGET : client.getRoiTarget());
        r.setVaSharePct(va);
        // h.getProfit() already has the monthly ads cost taken off; it is money the client put in too.
        BigDecimal cost = money(nz(stock.getRoiCost()).add(nz(drop.getRoiCost())).add(nz(ads)));
        BigDecimal profit = money(nz(h.getProfit()));
        r.setAdsCost(money(nz(ads)));
        r.setMoneyIn(cost);
        r.setProfit(profit);
        r.setRoi(ClientRoiCalc.roi(profit, cost));
        r.setVaShare(ClientRoiCalc.vaShare(profit, va));
        r.setClientProfit(ClientRoiCalc.clientProfit(profit, va));
        r.setClientRoi(ClientRoiCalc.roi(r.getClientProfit(), cost));
        r.setEstimated(stock.isProfitEstimated());

        BigDecimal prevProfit = nz(stock.getPreviousProfit()).add(nz(drop.getPreviousProfit())).subtract(nz(prevAds));
        BigDecimal prevCost = (v == null ? BigDecimal.ZERO : nz(v.getPrevious().getRoiCost())).add(nz(dropPrevCost)).add(nz(prevAds));
        r.setPreviousClientRoi(ClientRoiCalc.roi(ClientRoiCalc.clientProfit(prevProfit, va), prevCost));
        if (r.getClientRoi() != null && r.getPreviousClientRoi() != null) {
            r.setClientRoiChange(r.getClientRoi().subtract(r.getPreviousClientRoi()));
        }

        if (v != null && v.getItemCount() > 0) {
            r.setHasStock(true);
            r.setOnTheWay(money(v.getCashOnTheWay()));
            StockDashboardView.PaybackSummary p = v.getPayback();
            if (p != null) {
                r.setStockToRecover(money(p.getToRecover()));
                r.setStockOnShelf(money(p.getOnShelf()));
                r.setOpenDeliveries(p.getOpen());
                r.setWontPayBack(p.getWontPayBack());
                r.setNoSales(p.getNoSales());
                r.setPaidBackInPeriod(p.getPaidBackInPeriod());
                r.setAvgDaysToPayBack(p.getAvgDaysToPayBack());
            }
            v.getAttention().stream().filter(a -> "payback".equals(a.getKey())).findFirst()
                    .ifPresent(a -> r.setShortfall(money(a.getAmount())));
        }

        // ── 12 months, counted like the period figures ──
        LocalDate start = ClientRoiCalc.trendStart(to);
        ClientRoiCalc.Months months = new ClientRoiCalc.Months();
        if (v != null) {
            // Cancelled orders too: their kept loss (0 for most) counts, like on the stock dashboard.
            for (SalesOrder o : orderRepository.findInRange(client.getId(), start.atStartOfDay(), to.plusDays(1).atStartOfDay(), EnumSet.noneOf(OrderStatus.class))) {
                String oc = StringUtils.isNullOrEmpty(o.getCurrencyType()) ? currency : o.getCurrencyType();
                if (o.getOrderDate() == null || !currency.equalsIgnoreCase(oc)) {
                    continue;
                }
                months.add(o.getOrderDate().toLocalDate(), StockDashboardServiceImpl.profitOf(o), StockDashboardServiceImpl.roiCostOf(o),
                        o.getStatus() != OrderStatus.REFUNDED && o.getStatus() != OrderStatus.CANCELLED, o.isProfitEstimated());
            }
        }
        if (drop.isActive()) {
            for (DropshipOrder o : dropshipOrders(client.getId(), start, to, zone)) {
                months.add(day(o, zone), DropshipProfitMath.profit(o, rules), DropshipProfitMath.roiCost(o, rules),
                        !DropshipProfitMath.CANCELLED.equals(o.getStatus()), false);
            }
        }
        if (client.getMonthlyAdsCost() != null && client.getMonthlyAdsCost().signum() > 0) {
            for (java.time.YearMonth m = java.time.YearMonth.from(start); !m.isAfter(java.time.YearMonth.from(to)); m = m.plusMonths(1)) {
                LocalDate end = m.atEndOfMonth().isAfter(to) ? to : m.atEndOfMonth();
                months.addCost(m.atDay(1), ClientRoiCalc.adsCost(client.getMonthlyAdsCost(), m.atDay(1), end));
            }
        }
        r.setMonths(months.rows(to, va));
        return r;
    }

    // ================================================================ dropshipping

    private List<DropshipOrder> dropshipOrders(String clientId, LocalDate from, LocalDate to, ZoneId zone) {
        Query q = new Query(Criteria.where("clientId").is(clientId)
                .and("date").gte(from.atStartOfDay(zone).toInstant()).lt(to.plusDays(1).atStartOfDay(zone).toInstant()));
        return mongo.find(q, DropshipOrder.class, DropshipDataService.ORDERS).stream().filter(o -> o.getDate() != null).toList();
    }

    private static Part dropPart(boolean active, List<DropshipOrder> now, List<DropshipOrder> before, DropshipProfitRules rules) {
        Part p = new Part();
        p.setActive(active);
        BigDecimal sales = BigDecimal.ZERO, profit = BigDecimal.ZERO, lost = BigDecimal.ZERO, cost = BigDecimal.ZERO;
        for (DropshipOrder o : now) {
            BigDecimal pr = DropshipProfitMath.profit(o, rules);
            sales = sales.add(DropshipProfitMath.sale(o));
            profit = profit.add(pr);
            cost = cost.add(DropshipProfitMath.roiCost(o, rules));
            if (DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
                p.setCancelled(p.getCancelled() + 1);
                continue;
            }
            p.setOrders(p.getOrders() + 1);
            p.setUnits(p.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            if (DropshipProfitMath.REFUNDED.equals(o.getStatus())) {
                p.setRefunded(p.getRefunded() + 1);
            }
            if (pr.compareTo(LOSS) < 0) {
                p.setLossOrders(p.getLossOrders() + 1);
                lost = lost.add(pr.negate());
            }
        }
        BigDecimal prevSales = BigDecimal.ZERO, prevProfit = BigDecimal.ZERO;
        for (DropshipOrder o : before) {
            prevSales = prevSales.add(DropshipProfitMath.sale(o));
            prevProfit = prevProfit.add(DropshipProfitMath.profit(o, rules));
        }
        p.setSales(money(sales));
        p.setProfit(money(profit));
        p.setLossAmount(money(lost));
        p.setMargin(pct(p.getProfit(), p.getSales()));
        p.setRoiCost(money(cost));
        p.setRoi(ClientRoiCalc.roi(p.getProfit(), p.getRoiCost()));
        p.setPreviousSales(money(prevSales));
        p.setPreviousProfit(money(prevProfit));
        p.setSalesChangePct(DashboardMath.changePct(p.getSales(), p.getPreviousSales()));
        p.setProfitChangePct(DashboardMath.changePct(p.getProfit(), p.getPreviousProfit()));
        return p;
    }

    record DropshipSideResult(ClientDetailView.DropshipSide side, List<AttentionItem> attention) {
    }

    private DropshipSideResult dropshipSide(String clientId, List<DropshipProduct> products, List<DropshipOrder> now,
                                            DropshipProfitRules rules, ZoneId zone, LocalDate today, String currency) {
        DropshipProfitRules r = rules == null ? DropshipProfitFormulaService.defaults() : rules;
        ClientDetailView.DropshipSide s = new ClientDetailView.DropshipSide();
        List<AttentionItem> att = new ArrayList<>();
        s.setProducts(products.size());
        s.setProductsWithoutCost((int) products.stream().filter(p -> p.getLastUnitCost() == null || p.getLastUnitCost().signum() <= 0).count());
        s.setProductsWithoutLink((int) products.stream().filter(p -> StringUtils.isNullOrEmpty(p.getAliexpressUrl())).count());
        s.setCustomFormula(rules != null && !DropshipProfitFormulaService.isDefault(rules));

        // Orders not sent yet, any date.
        Query open = new Query(Criteria.where("clientId").is(clientId).and("status").in("Pending", "Ordered"));
        open.fields().include("date", "itemTitle");
        List<DropshipOrder> waiting = mongo.find(open, DropshipOrder.class, DropshipDataService.ORDERS);
        s.setOpenOrders(waiting.size());
        Instant oldest = waiting.stream().map(DropshipOrder::getDate).filter(java.util.Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        Integer oldestDays = oldest == null ? null : (int) Math.max(0, ChronoUnit.DAYS.between(oldest.atZone(zone).toLocalDate(), today));
        s.setOldestOpenDays(oldestDays);
        if (!waiting.isEmpty()) {
            boolean late = oldestDays != null && oldestDays > OPEN_ORDER_LATE_DAYS;
            att.add(new AttentionItem("open-orders", "dropship", late ? "warn" : "info",
                    waiting.size() + " dropshipping order(s) not sent yet",
                    late ? "The oldest is " + oldestDays + " days old · order from the supplier and mark them dispatched"
                            : "Pending or ordered from the supplier · mark them dispatched once they ship",
                    waiting.size(), null, "/dropshipping-orders", null));
        }

        // Statuses in the period.
        Map<String, Integer> statuses = new LinkedHashMap<>();
        for (String st : List.of("Pending", "Ordered", "Dispatched", "Delivered", "Refunded", "Cancelled")) {
            statuses.put(st, 0);
        }
        List<String> lossTitles = new ArrayList<>();
        BigDecimal lost = BigDecimal.ZERO;
        int losses = 0, noCost = 0, noFee = 0, refunded = 0;
        BigDecimal refundLost = BigDecimal.ZERO;
        for (DropshipOrder o : now) {
            statuses.merge(o.getStatus() == null ? "Pending" : o.getStatus(), 1, Integer::sum);
            if (DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
                continue;
            }
            BigDecimal pr = DropshipProfitMath.profit(o, rules);
            boolean refund = DropshipProfitMath.REFUNDED.equals(o.getStatus());
            if (refund) {
                refunded++;
                refundLost = refundLost.add(pr.negate().max(BigDecimal.ZERO));
            } else if (pr.compareTo(LOSS) < 0) {
                losses++;
                lost = lost.add(pr.negate());
                if (o.getItemTitle() != null && !lossTitles.contains(o.getItemTitle())) {
                    lossTitles.add(o.getItemTitle());
                }
            }
            if (r.getDeduct().isProductCost() && nz(o.getProductCost()).signum() <= 0) {
                noCost++;
            }
            if (!refund && r.getDeduct().isEbayFees() && nz(o.getEbayFees()).signum() <= 0 && DropshipProfitMath.sale(o).signum() > 0) {
                noFee++;
            }
        }
        statuses.forEach((k, n) -> s.getStatuses().add(new ClientDetailView.StatusCount(k, n)));
        if (losses > 0) {
            att.add(new AttentionItem("drop-losses", "dropship", "danger", losses + " dropshipping order(s) sold at a loss",
                    names(lossTitles) + " · check the price, item cost and fees", losses, money(lost), "/dropshipping-orders", null));
        }
        if (noCost > 0) {
            att.add(new AttentionItem("missing-cost", "dropship", "warn", noCost + " order(s) without an item cost",
                    "Their profit looks higher than it is · add what you paid the supplier", noCost, null, "/dropshipping-orders", null));
        }
        if (noFee > 0) {
            att.add(new AttentionItem("missing-fee", "dropship", "info", noFee + " order(s) without a marketplace fee",
                    "Add the final value fee so the profit is right", noFee, null, "/dropshipping-orders", null));
        }
        if (refunded > 0) {
            att.add(new AttentionItem("drop-refunds", "dropship", "info", refunded + " dropshipping order(s) refunded",
                    refundLost.signum() > 0 ? "They cost " + currency + " " + refundLost.setScale(2, RoundingMode.HALF_UP).toPlainString() + " that won't come back" : "No costs lost",
                    refunded, money(refundLost), "/dropshipping-orders", null));
        }

        // Supplier claims still waiting for an answer, any date.
        Query claims = new Query(Criteria.where("clientId").is(clientId).and("supplierClaim.status").is("OPEN"));
        claims.fields().include("supplierClaim", "orderNumber");
        List<DropshipOrder> openClaims = mongo.find(claims, DropshipOrder.class, DropshipDataService.ORDERS);
        if (!openClaims.isEmpty()) {
            BigDecimal expected = openClaims.stream().map(o -> nz(o.getSupplierClaim().getAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
            LocalDate oldestClaim = openClaims.stream().map(o -> o.getSupplierClaim().getDate()).filter(java.util.Objects::nonNull)
                    .min(Comparator.naturalOrder()).orElse(null);
            long claimDays = oldestClaim == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(oldestClaim, today));
            att.add(new AttentionItem("drop-claims", "dropship", claimDays > 14 ? "warn" : "info",
                    openClaims.size() + " supplier claim(s) still open",
                    (expected.signum() > 0 ? currency + " " + expected.setScale(2, RoundingMode.HALF_UP).toPlainString() + " expected back · " : "")
                            + (claimDays > 0 ? "oldest opened " + claimDays + " days ago · " : "")
                            + "mark them recovered or rejected once the supplier answers",
                    openClaims.size(), expected.signum() > 0 ? money(expected) : null, "/dropshipping-orders", null));
        }
        return new DropshipSideResult(s, att);
    }

    // ================================================================ products & orders

    private static void products(ClientDetailView d, List<SalesOrder> stockOrders, List<DropshipOrder> dropNow,
                                 DropshipProfitRules rules, BigDecimal totalProfit) {
        Map<String, Product> all = new LinkedHashMap<>();
        for (SalesOrder o : stockOrders) {
            if (o.getItemId() == null) {
                continue;
            }
            Product p = all.computeIfAbsent("s:" + o.getItemId(), k -> product("stock", o.getItemId(), o.getItemTitle(), o.getItemNumber()));
            boolean refunded = o.getStatus() == OrderStatus.REFUNDED;
            if (!refunded) {
                p.setOrders(p.getOrders() + 1);
                p.setUnits(p.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            }
            p.setSales(p.getSales().add(refunded ? BigDecimal.ZERO : nz(o.netRevenue())));
            p.setProfit(p.getProfit().add(stockProfit(o)));
        }
        for (DropshipOrder o : dropNow) {
            if (o.getItemId() == null || DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
                continue;
            }
            Product p = all.computeIfAbsent("d:" + o.getItemId(), k -> product("dropship", o.getItemId(), o.getItemTitle(), o.getItemNumber()));
            p.setOrders(p.getOrders() + 1);
            p.setUnits(p.getUnits() + (o.getQuantity() == null ? 0 : o.getQuantity()));
            p.setSales(p.getSales().add(DropshipProfitMath.sale(o)));
            p.setProfit(p.getProfit().add(DropshipProfitMath.profit(o, rules)));
        }
        for (Product p : all.values()) {
            p.setSales(money(p.getSales()));
            p.setProfit(money(p.getProfit()));
            p.setMargin(pct(p.getProfit(), p.getSales()));
        }
        // Share of the profit the profitable products made, so it never goes above 100% when another product lost money.
        BigDecimal positive = all.values().stream().map(Product::getProfit).filter(x -> x.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        for (Product p : all.values()) {
            p.setProfitSharePct(positive.signum() > 0 && p.getProfit().signum() > 0 ? share(p.getProfit(), positive) : null);
        }
        d.setTopProducts(all.values().stream().filter(p -> p.getProfit().signum() >= 0 && (p.getOrders() > 0 || p.getProfit().signum() > 0))
                .sorted(Comparator.comparing(Product::getProfit).reversed().thenComparing(Product::getSales, Comparator.reverseOrder()))
                .limit(TOP).toList());
        d.setLossProducts(all.values().stream().filter(p -> p.getProfit().compareTo(LOSS) < 0)
                .sorted(Comparator.comparing(Product::getProfit)).limit(LOSERS).toList());
    }

    private static Product product(String kind, String id, String title, String itemNumber) {
        Product p = new Product();
        p.setKind(kind);
        p.setId(id);
        p.setTitle(StringUtils.isNullOrEmpty(title) ? "(no name)" : title);
        p.setItemNumber(itemNumber);
        return p;
    }

    private List<RecentOrder> recentOrders(String clientId, String currency, boolean stockOk, boolean dropActive,
                                           DropshipProfitRules rules, ZoneId zone) {
        List<RecentOrder> list = new ArrayList<>();
        if (stockOk) {
            Query q = new Query(Criteria.where("clientId").is(clientId)).with(Sort.by(Sort.Order.desc("orderDate"), Sort.Order.desc("createdDate"))).limit(RECENT);
            for (SalesOrder o : mongo.find(q, SalesOrder.class)) {
                if (o.getOrderDate() == null) {
                    continue;
                }
                String oc = StringUtils.isNullOrEmpty(o.getCurrencyType()) ? currency : o.getCurrencyType();
                RecentOrder r = new RecentOrder();
                r.setKind("stock");
                r.setId(o.getId());
                r.setDate(o.getOrderDate().toLocalDate());
                r.setOrderNumber(o.getEbayOrderNumber());
                r.setTitle(o.getItemTitle());
                r.setQuantity(o.getQuantity() == null ? 0 : o.getQuantity());
                boolean sameCurrency = currency.equalsIgnoreCase(oc);
                r.setSale(sameCurrency ? (o.getStatus() == OrderStatus.CANCELLED || o.getStatus() == OrderStatus.REFUNDED ? money(BigDecimal.ZERO) : money(o.netRevenue())) : null);
                r.setProfit(!sameCurrency || o.getStatus() == OrderStatus.CANCELLED ? null : money(stockProfit(o)));
                r.setStatus(o.getStatus() == null ? "Pending" : o.getStatus().getLabel());
                r.setTone(stockTone(o.getStatus()));
                r.setEstimated(o.isProfitEstimated());
                list.add(r);
            }
        }
        if (dropActive) {
            Query q = new Query(Criteria.where("clientId").is(clientId)).with(Sort.by(Sort.Order.desc("date"), Sort.Order.desc("createdAt"))).limit(RECENT);
            for (DropshipOrder o : mongo.find(q, DropshipOrder.class, DropshipDataService.ORDERS)) {
                if (o.getDate() == null) {
                    continue;
                }
                RecentOrder r = new RecentOrder();
                r.setKind("dropship");
                r.setId(o.getId());
                r.setDate(day(o, zone));
                r.setOrderNumber(o.getOrderNumber());
                r.setTitle(o.getItemTitle());
                r.setQuantity(o.getQuantity() == null ? 0 : o.getQuantity());
                r.setSale(DropshipProfitMath.sale(o));
                r.setProfit(DropshipProfitMath.CANCELLED.equals(o.getStatus()) ? null : DropshipProfitMath.profit(o, rules));
                r.setStatus(o.getStatus() == null ? "Pending" : o.getStatus());
                r.setTone(dropTone(o.getStatus()));
                list.add(r);
            }
        }
        list.sort(Comparator.comparing(RecentOrder::getDate).reversed());
        return list.size() > RECENT ? new ArrayList<>(list.subList(0, RECENT)) : list;
    }

    static String stockTone(OrderStatus s) {
        if (s == null) {
            return "info";
        }
        return switch (s) {
            case DELIVERED -> "good";
            case ORDERED_FROM_SUPPLIER -> "violet";
            case RETURN_REQUESTED -> "warn";
            case REFUNDED -> "danger";
            case CANCELLED -> "muted";
            default -> "info";
        };
    }

    static String dropTone(String s) {
        return switch (s == null ? "" : s) {
            case "Delivered" -> "good";
            case "Ordered" -> "violet";
            case "Refunded" -> "danger";
            case "Cancelled" -> "muted";
            case "Pending" -> "warn";
            default -> "info";
        };
    }

    // ================================================================ insights

    private static ClientDetailView.Insights insights(List<SalesOrder> stockOrders, List<DropshipOrder> dropNow, DropshipProfitRules rules,
                                                      ZoneId zone, LocalDate today, ClientDetailView d) {
        ClientDetailView.Insights in = new ClientDetailView.Insights();
        Map<LocalDate, BigDecimal> profitByDay = new TreeMap<>();
        Map<LocalDate, Integer> ordersByDay = new TreeMap<>();
        Map<DayOfWeek, Integer> byWeekday = new EnumMap<>(DayOfWeek.class);
        for (SalesOrder o : stockOrders) {
            LocalDate day = o.getOrderDate().toLocalDate();
            profitByDay.merge(day, stockProfit(o), BigDecimal::add);
            if (o.getStatus() != OrderStatus.REFUNDED) {
                ordersByDay.merge(day, 1, Integer::sum);
                byWeekday.merge(day.getDayOfWeek(), 1, Integer::sum);
            }
        }
        for (DropshipOrder o : dropNow) {
            if (DropshipProfitMath.CANCELLED.equals(o.getStatus())) {
                continue;
            }
            LocalDate day = day(o, zone);
            profitByDay.merge(day, DropshipProfitMath.profit(o, rules), BigDecimal::add);
            ordersByDay.merge(day, 1, Integer::sum);
            byWeekday.merge(day.getDayOfWeek(), 1, Integer::sum);
        }
        profitByDay.entrySet().stream().max(Map.Entry.<LocalDate, BigDecimal>comparingByValue().thenComparing(Map.Entry::getKey))
                .filter(e -> e.getValue().signum() > 0)
                .ifPresent(e -> {
                    in.setBestDay(e.getKey());
                    in.setBestDayProfit(money(e.getValue()));
                    in.setBestDayOrders(ordersByDay.getOrDefault(e.getKey(), 0));
                });
        int totalOrders = byWeekday.values().stream().mapToInt(Integer::intValue).sum();
        if (totalOrders >= 5) {
            byWeekday.entrySet().stream().max(Map.Entry.comparingByValue()).ifPresent(e -> {
                in.setBusiestWeekday(e.getKey().name());
                in.setBusiestWeekdayOrders(e.getValue());
            });
        }
        in.setActiveDays((int) ordersByDay.values().stream().filter(n -> n > 0).count());
        if (!d.getTopProducts().isEmpty() && d.getTopProducts().get(0).getProfitSharePct() != null) {
            in.setTopProduct(d.getTopProducts().get(0).getTitle());
            in.setTopProductSharePct(d.getTopProducts().get(0).getProfitSharePct());
        }
        d.getRecentOrders().stream().map(RecentOrder::getDate).max(Comparator.naturalOrder()).ifPresent(last -> {
            in.setLastOrderDate(last);
            in.setDaysSinceLastOrder((int) Math.max(0, ChronoUnit.DAYS.between(last, today)));
        });
        return in;
    }

    // ================================================================ helpers

    private static LocalDate day(DropshipOrder o, ZoneId zone) {
        return o.getDate().atZone(zone).toLocalDate();
    }

    /** Stored profit (refunds included), or sale minus the basic costs when it couldn't be worked out. */
    private static BigDecimal stockProfit(SalesOrder o) {
        if (o.getNetProfit() != null) {
            return o.getNetProfit();
        }
        return nz(o.getSalePrice()).subtract(nz(o.getEbayFees())).subtract(nz(o.getShippingCost())).subtract(nz(o.getCostOfGoods()));
    }

    private static String names(List<String> titles) {
        String shown = String.join(", ", titles.stream().limit(3).toList());
        return titles.size() > 3 ? shown + " +" + (titles.size() - 3) + " more" : shown;
    }

    static BigDecimal share(BigDecimal part, BigDecimal whole) {
        if (whole == null || whole.signum() <= 0 || part == null) {
            return null;
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 1, RoundingMode.HALF_UP);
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
}
