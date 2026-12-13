package org.example.Service.profit;

import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.Service.stock.StockLedger;
import org.example.common.TransactionRunner;
import org.example.entity.Client;
import org.example.entity.DropshipProfitRules;
import org.example.entity.SalesOrder;
import org.example.repository.ClientRepository;
import org.example.repository.SalesOrderRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * After a client's stock profit formula changed: recalculates the profit stored on every stock order of the client,
 * so the orders page, the dashboards and the reports all show the same numbers.
 * The structured formula takes over from the old free-text formula ({@link Client#getProfitFormula()}), which is cleared.
 */
@Component
public class StockProfitRecalculator implements DropshipProfitFormulaService.StockRecalculator {

    private final SalesOrderRepository orders;
    private final ClientRepository clients;
    private final ProfitCalculator calculator;
    private final StockLedger ledger;
    private final TransactionRunner tx;

    public StockProfitRecalculator(SalesOrderRepository orders, ClientRepository clients, ProfitCalculator calculator,
                                   StockLedger ledger, TransactionRunner tx) {
        this.orders = orders;
        this.clients = clients;
        this.calculator = calculator;
        this.ledger = ledger;
        this.tx = tx;
    }

    @Override
    public int recalculate(String clientId, DropshipProfitRules rules) {
        return tx.run(() -> {
            Client client = clients.findById(clientId).orElse(null);
            if (client != null && client.getProfitFormula() != null) {
                client.setProfitFormula(null);
                clients.save(client);
            }
            List<SalesOrder> list = orders.findByClientId(clientId);
            Map<String, BigDecimal> estimates = new HashMap<>();
            LocalDateTime now = LocalDateTime.now();
            for (SalesOrder o : list) {
                BigDecimal estimate = o.getItemId() == null ? BigDecimal.ZERO
                        : estimates.computeIfAbsent(o.getItemId(), ledger::estimatedUnitCost);
                calculator.apply(o, client, estimate, rules);
                o.setUpdatedDate(now);
            }
            orders.saveAll(list);
            return list.size();
        });
    }
}
