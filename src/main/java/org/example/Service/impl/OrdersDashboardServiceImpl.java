package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.OrdersDashboardService;
import org.example.Service.dashboard.DashboardMath;
import org.example.Service.dashboard.OrdersDashboardCalc;
import org.example.Service.dashboard.OrdersGoalCalc;
import org.example.Service.dashboard.OrdersInsightsCalc;
import org.example.Service.stock.StockSnapshotService;
import org.example.Util.StringUtils;
import org.example.bean.requests.OrderGoalReqParam;
import org.example.bean.response.OrdersDashboardView;
import org.example.bean.response.OrdersDashboardView.Attention;
import org.example.bean.response.OrdersDashboardView.ItemRow;
import org.example.bean.response.OrdersOverviewView;
import org.example.common.BusinessException;
import org.example.config.access.HiddenAttentionAdvice;
import org.example.config.access.HiddenFieldsModule;
import org.example.config.access.Perm;
import org.example.common.CommonView;
import org.example.entity.Client;
import org.example.entity.OrderGoal;
import org.example.entity.SalesOrder;
import org.example.repository.ClientRepository;
import org.example.repository.OrderGoalRepository;
import org.example.repository.SalesOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Stock orders dashboard (one client), the all-clients overview and the monthly goal.
 * Every figure is worked out by the pure calculators in Service/dashboard.
 */
@Service
@RequiredArgsConstructor
public class OrdersDashboardServiceImpl implements OrdersDashboardService {

    private static final Logger LOG = LoggerFactory.getLogger(OrdersDashboardServiceImpl.class);
    static final int DEFAULT_DAYS = 15;
    static final int MAX_DAYS = 366;
    static final BigDecimal MAX_TARGET = new BigDecimal("10000000");
    static final int MAX_ORDERS_TARGET = 1_000_000;

    private final ClientRepository clientRepository;
    private final SalesOrderRepository orderRepository;
    private final OrderGoalRepository goalRepository;

    // ================================================================ one client

    @Override
    public CommonView getDashboard(String zone, String clientId, LocalDate fromParam, LocalDate toParam) {
        Client client = requireClient(clientId);
        LocalDate today = LocalDate.now();
        LocalDate[] p = period(fromParam, toParam, today);
        OrdersDashboardView v = build(client, orderRepository.findByClientId(client.getId()), p[0], p[1], today,
                goalRepository.findByClientId(client.getId()).orElse(null));
        String message = !v.isHasAnyOrders() ? "No stock orders yet. Record a sale in Stock orders to start."
                : v.isNoOrdersInPeriod() ? "No orders in this period" : "Dashboard ready";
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

    OrdersDashboardView build(Client client, List<SalesOrder> all, LocalDate from, LocalDate to, LocalDate today, OrderGoal goal) {
        long days = DashboardMath.days(from, to);
        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(days - 1);
        String currency = StockSnapshotService.currencyOf(client);

        OrdersDashboardView v = new OrdersDashboardView();
        v.setClientId(client.getId());
        v.setClientName(client.getClientName());
        v.setCurrency(currency);
        v.setFrom(from);
        v.setTo(to);
        v.setDays(days);
        v.setPreviousFrom(prevFrom);
        v.setPreviousTo(prevTo);
        v.setGeneratedAt(LocalDateTime.now());
        v.setLateAfterDays(OrdersDashboardCalc.LATE_AFTER_DAYS);
        v.setHasAnyOrders(!all.isEmpty());

        // Money can only be added up in one currency: the client's.
        v.setOtherCurrencyOrders((int) all.stream()
                .filter(o -> OrdersDashboardCalc.in(o, from, to) && !OrdersDashboardCalc.sameCurrency(o, currency)).count());
        List<SalesOrder> sameCurrency = all.stream().filter(o -> OrdersDashboardCalc.sameCurrency(o, currency)).toList();
        List<SalesOrder> current = sameCurrency.stream().filter(o -> OrdersDashboardCalc.in(o, from, to)).toList();
        List<SalesOrder> previous = sameCurrency.stream().filter(o -> OrdersDashboardCalc.in(o, prevFrom, prevTo)).toList();

        v.setCurrent(OrdersDashboardCalc.kpis(current));
        v.setPrevious(OrdersDashboardCalc.kpis(previous));
        v.setNoOrdersInPeriod(v.getCurrent().getOrders() == 0);

        DashboardMath.Granularity g = DashboardMath.granularity(days);
        v.setGranularity(g.name());
        v.setSeries(OrdersDashboardCalc.series(current, from, to, g));
        v.setWaterfall(OrdersDashboardCalc.waterfall(v.getCurrent()));

        List<ItemRow> items = OrdersDashboardCalc.items(current);
        v.setTopItems(OrdersDashboardCalc.top(items));
        v.setLossItems(OrdersDashboardCalc.losses(items));
        int roiTarget = client.getRoiTarget() == null ? Client.DEFAULT_ROI_TARGET : client.getRoiTarget();
        List<ItemRow> lowRoi = OrdersDashboardCalc.belowRoiTarget(items, roiTarget);
        v.setRoiTarget(roiTarget);
        v.setLowRoiCount(lowRoi.size());
        v.setLowRoiItems(lowRoi.stream().limit(OrdersDashboardCalc.TOP_ITEMS).toList());
        v.setToShip(OrdersDashboardCalc.toShip(all, today));
        v.setBestDay(OrdersDashboardCalc.bestDay(current, days));
        v.setAttention(OrdersDashboardCalc.attention(all, current, v.getCurrent(), v.getPrevious(), v.getToShip(),
                v.getLossItems(), v.getBestDay(), today, currency));

        // Phase 2 and 3: a problem in one section must not take down the whole dashboard.
        safe(v, "Shipping speed", () -> {
            v.setShipping(OrdersInsightsCalc.shipping(current, OrdersDashboardCalc.LATE_AFTER_DAYS));
            v.setPreviousShipping(OrdersInsightsCalc.shipping(previous, OrdersDashboardCalc.LATE_AFTER_DAYS));
        });
        safe(v, "Returns", () -> v.setReturns(OrdersInsightsCalc.returns(all, current, today)));
        safe(v, "Best days and hours", () -> v.setHeatmap(OrdersInsightsCalc.heatmap(current)));
        safe(v, "This month and goal", () -> {
            v.setMonth(OrdersGoalCalc.month(sameCurrency, today));
            v.setGoal(OrdersGoalCalc.goal(goal, v.getMonth()));
        });
        safe(v, "Repeat buyers", () -> v.setBuyers(OrdersGoalCalc.buyers(all, current, from)));
        safe(v, "Alerts", () -> addExtraAlerts(v));
        return v;
    }

    private void addExtraAlerts(OrdersDashboardView v) {
        List<Attention> extra = new ArrayList<>();
        var s = v.getShipping();
        if (s.getMeasured() >= 3 && s.getOnTimePct() != null && s.getOnTimePct().compareTo(BigDecimal.valueOf(80)) < 0) {
            extra.add(new Attention("slow-shipping", "warn",
                    "Only " + plain(s.getOnTimePct()) + "% of orders shipped within " + OrdersDashboardCalc.LATE_AFTER_DAYS + " days",
                    "Faster handling helps your eBay seller rating and search ranking.", s.getMeasured(), null, null));
        }
        v.getReturns().getByItem().stream()
                .filter(i -> i.getReturned() >= 2 && i.getRate().compareTo(BigDecimal.valueOf(20)) >= 0)
                .findFirst()
                .ifPresent(i -> extra.add(new Attention("return-hotspot", "warn",
                        "\"" + i.getItemTitle() + "\" comes back a lot (" + plain(i.getRate()) + "%)",
                        i.getReturned() + " of " + i.getShipped() + " shipped were returned"
                                + (i.getTopReason() == null ? "." : ", mostly \"" + i.getTopReason().toLowerCase() + "\". Check the listing and the item."),
                        i.getReturned(), null, "REFUNDS")));
        if (v.getLowRoiCount() > 0) {
            ItemRow w = v.getLowRoiItems().get(0);
            extra.add(new Attention("low-roi", "warn",
                    v.getLowRoiCount() + " item(s) below your " + v.getRoiTarget() + "% ROI target",
                    "Lowest: \"" + w.getItemTitle() + "\" returned " + plain(w.getRoi()) + "% on what it cost."
                            + " A higher price or a cheaper supplier would lift it.",
                    v.getLowRoiCount(), null, null));
        }
        var goal = v.getGoal();
        var m = v.getMonth();
        if (goal.isSet() && "BEHIND".equals(goal.getStatus()) && m.getDaysElapsed() >= 5) {
            extra.add(new Attention("goal-behind", "warn", "Behind this month's goal",
                    goal.getProfitTarget() != null
                            ? plain(goal.getProfitPct()) + "% reached with " + Math.round(m.getDaysElapsed() * 100.0 / m.getDaysInMonth())
                              + "% of the month gone. You need about " + OrdersDashboardCalc.fmtPublic(goal.getNeededPerDay(), v.getCurrency()) + " profit a day."
                            : m.getOrdersSoFar() + " of " + goal.getOrdersTarget() + " orders so far.",
                    0, null, null));
        }
        // Keep the cheer last.
        int at = v.getAttention().size();
        for (int i = 0; i < v.getAttention().size(); i++) {
            if ("ok".equals(v.getAttention().get(i).getTone())) {
                at = i;
                break;
            }
        }
        v.getAttention().addAll(at, extra);
        if (goal.isSet() && "ACHIEVED".equals(goal.getStatus())) {
            v.getAttention().add(new Attention("goal-achieved", "ok", "Monthly goal reached! 🎯",
                    "You hit this month's target with " + (m.getDaysInMonth() - m.getDaysElapsed()) + " day(s) to spare.", 0, null, null));
        }
    }

    // ================================================================ all clients

    @Override
    public CommonView getOverview(String zone, String userId, LocalDate fromParam, LocalDate toParam, java.util.Set<String> onlyClientIds) {
        if (StringUtils.isNullOrEmpty(userId)) {
            throw BusinessException.badRequest("userId is required");
        }
        LocalDate today = LocalDate.now();
        LocalDate[] p = period(fromParam, toParam, today);
        OrdersOverviewView o = new OrdersOverviewView();
        o.setFrom(p[0]);
        o.setTo(p[1]);
        o.setDays(DashboardMath.days(p[0], p[1]));
        o.setPreviousTo(p[0].minusDays(1));
        o.setPreviousFrom(o.getPreviousTo().minusDays(o.getDays() - 1));
        o.setGeneratedAt(LocalDateTime.now());

        List<Client> clients = clientRepository.findByUserId(userId).stream()
                .filter(c -> onlyClientIds == null || onlyClientIds.contains(c.getId())).toList();
        Map<String, OrderGoal> goals = clients.isEmpty() ? Map.of()
                : goalRepository.findByClientIdIn(clients.stream().map(Client::getId).toList()).stream()
                  .collect(Collectors.toMap(OrderGoal::getClientId, Function.identity(), (a, b) -> a));
        Map<String, OrdersOverviewView.CurrencyTotal> totals = new LinkedHashMap<>();
        for (Client c : clients) {
            OrdersOverviewView.ClientRow r = new OrdersOverviewView.ClientRow();
            r.setClientId(c.getId());
            r.setClientName(StringUtils.isNullOrEmpty(c.getClientName()) ? "(unnamed client)" : c.getClientName());
            r.setCurrency(StockSnapshotService.currencyOf(c));
            try {
                OrdersDashboardView v = build(c, orderRepository.findByClientId(c.getId()), p[0], p[1], today, goals.get(c.getId()));
                fillRow(r, v);
            } catch (Exception ex) {
                // One client's data problem must not hide every other client.
                LOG.warn("Orders overview: client {} failed", c.getId(), ex);
                r.setStatus("FAILED");
                r.setTopAlert("Couldn't work out this client's figures. Open its dashboard to see why.");
            }
            o.getClients().add(r);
            if (!"FAILED".equals(r.getStatus())) {
                OrdersOverviewView.CurrencyTotal t = totals.computeIfAbsent(r.getCurrency(), cur -> {
                    OrdersOverviewView.CurrencyTotal n = new OrdersOverviewView.CurrencyTotal();
                    n.setCurrency(cur);
                    return n;
                });
                t.setClients(t.getClients() + 1);
                t.setOrders(t.getOrders() + r.getOrders());
                t.setOrderEarning(t.getOrderEarning().add(r.getOrderEarning()));
                t.setNetProfit(t.getNetProfit().add(r.getNetProfit()));
                t.setPreviousProfit(t.getPreviousProfit().add(r.getPreviousProfit()));
            }
            if ("ATTENTION".equals(r.getStatus())) {
                o.setClientsNeedingAttention(o.getClientsNeedingAttention() + 1);
            }
            o.setLateOrders(o.getLateOrders() + r.getLate());
            o.setOpenReturns(o.getOpenReturns() + r.getOpenReturns());
        }
        o.setTotals(new ArrayList<>(totals.values()));
        String message = clients.isEmpty() ? "No clients yet" : "Overview ready";
        return new CommonView(200, message, o);
    }

    private static void fillRow(OrdersOverviewView.ClientRow r, OrdersDashboardView v) {
        var k = v.getCurrent();
        r.setOrders(k.getOrders());
        r.setUnits(k.getUnits());
        r.setSales(k.getSales());
        r.setOrderEarning(k.getOrderEarning());
        r.setNetProfit(k.getNetProfit());
        r.setPreviousProfit(v.getPrevious().getNetProfit());
        r.setMargin(k.getMargin());
        r.setReturnRate(k.getReturnRate());
        r.setRefunds(k.getRefunds());
        r.setToShip(v.getToShip().getCount());
        r.setLate(v.getToShip().getLate());
        r.setOpenReturns(v.getReturns().getOpen().size());
        r.setLossOrders((int) v.getAttention().stream().filter(a -> "losses".equals(a.getKey())).mapToInt(Attention::getCount).sum());
        if (v.getGoal().isSet()) {
            r.setGoalPct(v.getGoal().getProfitPct() != null ? v.getGoal().getProfitPct() : v.getGoal().getOrdersPct());
            r.setGoalStatus(v.getGoal().getStatus());
        }
        // Only the alerts the caller may see (a team member's role can hide the money ones).
        List<Attention> todo = v.getAttention().stream()
                .filter(a -> !"ok".equals(a.getTone()) && !HiddenAttentionAdvice.hiddenFromCaller(a.getKey())).toList();
        r.setAlerts(todo.size());
        todo.stream().filter(a -> "danger".equals(a.getTone())).findFirst()
                .or(() -> todo.stream().findFirst())
                .ifPresent(a -> r.setTopAlert(a.getTitle()));
        // A small profit line, at most ~15 points.
        List<OrdersDashboardView.SeriesPoint> s = v.getSeries();
        int step = Math.max(1, (int) Math.ceil(s.size() / 15.0));
        for (int i = 0; i < s.size(); i += step) {
            BigDecimal sum = BigDecimal.ZERO;
            for (int j = i; j < Math.min(s.size(), i + step); j++) {
                sum = sum.add(s.get(j).getNetProfit());
            }
            r.getSpark().add(sum.setScale(2, RoundingMode.HALF_UP));
        }
        boolean urgent = todo.stream().anyMatch(a -> "danger".equals(a.getTone()));
        if (!v.isHasAnyOrders()) {
            r.setStatus("NEW");
        } else if (urgent) {
            r.setStatus("ATTENTION");
        } else if (v.isNoOrdersInPeriod()) {
            r.setStatus("NO_ORDERS");
        } else {
            r.setStatus("OK");
        }
    }

    // ================================================================ goal

    @Override
    public CommonView getGoal(String zone, String clientId) {
        Client c = requireClient(clientId);
        OrderGoal g = goalRepository.findByClientId(c.getId()).orElse(null);
        return new CommonView(200, g == null ? "No goal set yet" : "Goal fetched", g);
    }

    @Override
    public CommonView saveGoal(String zone, String clientId, OrderGoalReqParam req) {
        Client c = requireClient(clientId);
        if (req == null || (req.getMonthlyProfitTarget() == null && req.getMonthlyOrdersTarget() == null)) {
            throw BusinessException.badRequest("Enter a monthly profit target, an orders target, or both");
        }
        if (HiddenFieldsModule.hiddenFromCaller(Perm.SEE_PROFIT)) {
            // A team member who can't see profit sets the orders target; the profit target stays as it was.
            req.setMonthlyProfitTarget(goalRepository.findByClientId(c.getId()).map(OrderGoal::getMonthlyProfitTarget).orElse(null));
            if (req.getMonthlyProfitTarget() == null && req.getMonthlyOrdersTarget() == null) {
                throw BusinessException.badRequest("Enter a monthly orders target");
            }
        }
        BigDecimal profit = req.getMonthlyProfitTarget();
        if (profit != null) {
            if (profit.signum() <= 0) {
                throw BusinessException.badRequest("The profit target must be more than 0");
            }
            if (profit.compareTo(MAX_TARGET) > 0) {
                throw BusinessException.badRequest("The profit target is too large. Check for an extra digit.");
            }
            profit = profit.setScale(2, RoundingMode.HALF_UP);
        }
        Integer orders = req.getMonthlyOrdersTarget();
        if (orders != null && (orders < 1 || orders > MAX_ORDERS_TARGET)) {
            throw BusinessException.badRequest(orders < 1 ? "The orders target must be at least 1" : "The orders target is too large");
        }
        OrderGoal g = goalRepository.findByClientId(c.getId()).orElseGet(() -> {
            OrderGoal n = new OrderGoal();
            n.setClientId(c.getId());
            n.setCreatedDate(LocalDateTime.now());
            return n;
        });
        boolean isNew = g.getId() == null;
        g.setMonthlyProfitTarget(profit);
        g.setMonthlyOrdersTarget(orders);
        g.setUpdatedDate(LocalDateTime.now());
        OrderGoal saved = goalRepository.save(g);
        String what = profit != null && orders != null
                ? OrdersDashboardCalc.fmtPublic(profit, StockSnapshotService.currencyOf(c)) + " profit and " + orders + " orders"
                : profit != null ? OrdersDashboardCalc.fmtPublic(profit, StockSnapshotService.currencyOf(c)) + " profit" : orders + " orders";
        return new CommonView(200, (isNew ? "Goal set: " : "Goal updated: ") + what + " a month", saved);
    }

    @Override
    public CommonView deleteGoal(String zone, String clientId) {
        Client c = requireClient(clientId);
        if (goalRepository.findByClientId(c.getId()).isEmpty()) {
            throw BusinessException.notFound("There's no goal to remove. It may already have been removed.");
        }
        goalRepository.deleteByClientId(c.getId());
        return new CommonView(200, "Goal removed");
    }

    // ================================================================ helpers

    private Client requireClient(String clientId) {
        if (StringUtils.isNullOrEmpty(clientId)) {
            throw BusinessException.badRequest("Choose a client first");
        }
        return clientRepository.findById(clientId)
                .orElseThrow(() -> BusinessException.notFound("Client not found. It may have been deleted."));
    }

    private static void safe(OrdersDashboardView v, String section, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException ex) {
            LOG.warn("Orders dashboard section '{}' failed for client {}", section, v.getClientId(), ex);
            v.getWarnings().add(section + " couldn't be worked out right now. The rest of the dashboard is up to date.");
        }
    }

    private static String plain(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
