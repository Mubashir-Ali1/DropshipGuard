package org.example.Service.profit;

import org.example.entity.DropshipProfitRules;

/** The stock-order profit formula a client saved, or null when it uses the default. */
@FunctionalInterface
public interface StockRulesSource {
    DropshipProfitRules rulesFor(String clientId);
}
