package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.dashboard.DashboardMath;
import org.example.Service.dashboard.DashboardMath.HealthInput;
import org.example.Service.dashboard.OrdersGoalCalc;
import org.example.bean.response.OrdersDashboardView;
import org.example.bean.response.OrdersDashboardView.Attention;
import org.example.bean.response.OrdersDashboardView.GoalView;
import org.example.bean.response.OrdersDashboardView.MonthView;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.entity.OrderGoal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What is worked out differently (not just blanked) for a team member whose role hides profit or costs. */
class HiddenForMembersTest {

    private static final AuthUser VA = new AuthUser("va-anna", "Anna", "a@x", "VA", false, false);
    private static final AuthUser NO_MONEY = new AuthUser("m-sara", "Sara", "s@x", "MEMBER", false, false, "va-anna",
            EnumSet.of(Perm.STOCK_VIEW, Perm.DROP_VIEW));

    private static void signedIn(AuthUser user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AuthInterceptor.ATTR, user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static OrdersDashboardView dashboard() {
        OrdersDashboardView v = new OrdersDashboardView();
        v.setAttention(List.of(
                new Attention("late-shipping", "danger", "2 orders are late", "", 2, null, null),
                new Attention("losses", "danger", "3 order(s) sold at a loss", "", 3, new BigDecimal("12"), null),
                new Attention("slow-stock", "warn", "Stock unsold", "£420 of stock", 4, new BigDecimal("420"), null)));
        return v;
    }

    private static List<String> keys(OrdersDashboardView v) {
        return v.getAttention().stream().map(Attention::getKey).toList();
    }

    @Test
    void moneyCardsAreLeftOutForAMemberWhoCantSeeTheMoney() {
        HiddenAttentionAdvice advice = new HiddenAttentionAdvice();
        signedIn(NO_MONEY);
        OrdersDashboardView v = dashboard();
        advice.beforeBodyWrite(new CommonView(200, "ok", v), null, null, null, null, null);
        assertEquals(List.of("late-shipping"), keys(v));

        signedIn(new AuthUser("m-sara", "Sara", "s@x", "MEMBER", false, false, "va-anna",
                EnumSet.of(Perm.STOCK_VIEW, Perm.SEE_PROFIT)));
        v = dashboard();
        advice.beforeBodyWrite(new CommonView(200, "ok", v), null, null, null, null, null);
        assertEquals(List.of("late-shipping", "losses"), keys(v));

        signedIn(VA);
        v = dashboard();
        advice.beforeBodyWrite(new CommonView(200, "ok", v), null, null, null, null, null);
        assertEquals(3, v.getAttention().size());
    }

    @Test
    void theHealthScoreStaysButItsProfitReasonsAreNotSpelledOut() {
        HealthInput in = new HealthInput(3, new BigDecimal("1000"), new BigDecimal("50"), new BigDecimal("5"), new BigDecimal("200"),
                1, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, 2);
        signedIn(VA);
        DashboardMath.Health va = DashboardMath.health(in);
        assertTrue(va.reasons().stream().anyMatch(r -> r.startsWith("Thin margin")), va.reasons().toString());

        signedIn(NO_MONEY);
        DashboardMath.Health member = DashboardMath.health(in);
        assertEquals(va.score(), member.score());
        assertEquals(va.grade(), member.grade());
        assertFalse(member.reasons().stream().anyMatch(r -> r.contains("margin") || r.contains("Profit down") || r.contains("loss")),
                member.reasons().toString());
        assertEquals(1, member.reasons().stream().filter(DashboardMath.PROFIT_REASON_HIDDEN::equals).count(), "said once");
        assertTrue(member.reasons().contains("1 item(s) about to run out"));
    }

    @Test
    void aMemberWhoCantSeeProfitFollowsTheOrdersTarget() {
        MonthView m = OrdersGoalCalc.month(List.of(), LocalDate.of(2026, 11, 10));
        OrderGoal both = new OrderGoal();
        both.setMonthlyProfitTarget(new BigDecimal("500"));
        both.setMonthlyOrdersTarget(40);
        OrderGoal profitOnly = new OrderGoal();
        profitOnly.setMonthlyProfitTarget(new BigDecimal("500"));

        signedIn(VA);
        assertEquals(0, new BigDecimal("500.00").compareTo(OrdersGoalCalc.goal(both, m).getProfitTarget()));

        signedIn(NO_MONEY);
        GoalView g = OrdersGoalCalc.goal(both, m);
        assertTrue(g.isSet());
        assertNull(g.getProfitTarget());
        assertNull(g.getProfitPct());
        assertEquals(40, g.getOrdersTarget());
        assertFalse(OrdersGoalCalc.goal(profitOnly, m).isSet(), "a profit-only goal isn't theirs to follow");
    }
}
