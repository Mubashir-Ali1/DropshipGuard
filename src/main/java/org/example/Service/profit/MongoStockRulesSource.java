package org.example.Service.profit;

import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.entity.DropshipProfitRules;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

/** Reads a client's saved stock profit formula (collection stock_profit_formulas). */
@Component
public class MongoStockRulesSource implements StockRulesSource {

    private final MongoTemplate mongo;

    public MongoStockRulesSource(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    @Override
    public DropshipProfitRules rulesFor(String clientId) {
        return DropshipProfitFormulaService.savedRules(mongo, DropshipProfitFormulaService.Scope.STOCK, clientId);
    }
}
