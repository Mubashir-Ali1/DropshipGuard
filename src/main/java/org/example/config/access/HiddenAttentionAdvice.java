package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.bean.response.ClientDetailView;
import org.example.bean.response.OrdersDashboardView;
import org.example.bean.response.StockDashboardView;
import org.example.common.CommonView;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The "needs attention" cards of the dashboards and the client page are written as sentences ("3 orders sold at a
 * loss", "£420 of stock won't pay back"). A team member whose role hides the numbers behind a card doesn't get that
 * card. Everything else about hiding is done field by field ({@link OnlyWith}).
 */
@ControllerAdvice
public class HiddenAttentionAdvice implements ResponseBodyAdvice<Object> {

    /** What a card's key needs to be shown; keys not listed are shown to everyone. */
    static final Map<String, Perm[]> NEEDS = Map.ofEntries(
            Map.entry("losses", new Perm[]{Perm.SEE_PROFIT}),
            Map.entry("drop-losses", new Perm[]{Perm.SEE_PROFIT}),
            Map.entry("low-roi", new Perm[]{Perm.SEE_PROFIT, Perm.STOCK_COSTS}),
            Map.entry("goal-behind", new Perm[]{Perm.SEE_PROFIT}),
            Map.entry("goal-achieved", new Perm[]{Perm.SEE_PROFIT}),
            Map.entry("best-day", new Perm[]{Perm.SEE_PROFIT}),
            Map.entry("formula", new Perm[]{Perm.SEE_PROFIT}),
            Map.entry("payback", new Perm[]{Perm.STOCK_COSTS}),
            Map.entry("slow-stock", new Perm[]{Perm.STOCK_COSTS}),
            Map.entry("claims", new Perm[]{Perm.STOCK_COSTS}),
            Map.entry("drop-claims", new Perm[]{Perm.DROP_COSTS}),
            Map.entry("missing-cost", new Perm[]{Perm.DROP_COSTS}));

    /** True when this card is hidden from the user. */
    public static boolean hides(AuthUser user, String key) {
        Perm[] needs = key == null ? null : NEEDS.get(key);
        return needs != null && HiddenFieldsModule.hidden(user, needs);
    }

    /** {@link #hides(AuthUser, String)} for the caller of this request. */
    public static boolean hiddenFromCaller(String key) {
        return hides(HiddenFieldsModule.caller(), key);
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request, ServerHttpResponse response) {
        AuthUser user = HiddenFieldsModule.caller();
        if (user == null || !user.member() || !(body instanceof CommonView cv)) {
            return body;
        }
        Object data = cv.getData();
        if (data instanceof OrdersDashboardView v) {
            v.setAttention(kept(user, v.getAttention(), OrdersDashboardView.Attention::getKey));
        } else if (data instanceof StockDashboardView v) {
            v.setAttention(kept(user, v.getAttention(), StockDashboardView.Attention::getKey));
        } else if (data instanceof ClientDetailView v) {
            v.setAttention(kept(user, v.getAttention(), ClientDetailView.AttentionItem::getKey));
        }
        return body;
    }

    /** The cards the user may see (a new list: the one given may be read-only). */
    static <T> List<T> kept(AuthUser user, List<T> items, Function<T, String> key) {
        return items == null ? null : new java.util.ArrayList<>(items.stream().filter(a -> !hides(user, key.apply(a))).toList());
    }
}
