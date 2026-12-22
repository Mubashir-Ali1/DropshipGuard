package org.example.Service.dropship;

import org.example.config.access.HiddenFieldsModule;
import org.example.config.access.Perm;
import org.example.entity.DropshipOrder;
import org.example.entity.DropshipProfitRules;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Dropshipping profit is normally worked out on the page, from the order's costs and the client's formula. A team
 * member who may see profit but not costs gets the order without its item cost, so the server works the profit out
 * for them ({@link DropshipOrder#getProfit()}).
 */
@Component
public class DropshipProfitFiller {

    private final DropshipProfitFormulaService formulas;

    public DropshipProfitFiller(DropshipProfitFormulaService formulas) {
        this.formulas = formulas;
    }

    /** True when the caller needs the profit from the server. */
    public static boolean needed() {
        return HiddenFieldsModule.hiddenFromCaller(Perm.DROP_COSTS) && !HiddenFieldsModule.hiddenFromCaller(Perm.SEE_PROFIT);
    }

    /** Fills in the profit of these orders (any clients) when the caller needs it. */
    public void fill(Collection<DropshipOrder> orders) {
        if (orders == null || orders.isEmpty() || !needed()) {
            return;
        }
        Map<String, DropshipProfitRules> rules = new HashMap<>();
        for (DropshipOrder o : orders) {
            if (o == null || o.getClientId() == null) {
                continue;
            }
            DropshipProfitRules r = rules.computeIfAbsent(o.getClientId(), id -> formulas.get(id).rules());
            o.setProfit(DropshipProfitMath.profit(o, r));
        }
    }

    public void fill(DropshipOrder order) {
        if (order != null) {
            fill(java.util.List.of(order));
        }
    }

    /** For the answers of the order endpoints: fills the order in whatever they return. */
    public <T> T filled(T result) {
        if (result instanceof DropshipOrder o) {
            fill(o);
        } else if (result instanceof DropshipDataService.OrderSaved s) {
            fill(s.order());
        } else if (result instanceof DropshipDataService.View v) {
            fill(v.orders());
        }
        return result;
    }

}
