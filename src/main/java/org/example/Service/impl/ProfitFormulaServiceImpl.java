package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.ProfitFormulaService;
import org.example.Service.profit.ProfitCalculator;
import org.example.Service.profit.ProfitFormulaEvaluator;
import org.example.Service.profit.ProfitInputs;
import org.example.Service.stock.StockLedger;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.TransactionRunner;
import org.example.entity.Client;
import org.example.entity.SalesOrder;
import org.example.repository.ClientRepository;
import org.example.repository.SalesOrderRepository;
import org.example.Service.dropship.DropshipProfitFormulaService;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ProfitFormulaServiceImpl implements ProfitFormulaService {

    private final ClientRepository clientRepository;
    private final SalesOrderRepository orderRepository;
    private final ProfitFormulaEvaluator evaluator;
    private final ProfitCalculator profitCalculator;
    private final StockLedger stockLedger;
    private final TransactionRunner tx;
    private final MongoTemplate mongo;

    @Override
    public CommonView getFormula(String zone, String clientId) {
        Client client = requireClient(clientId);
        return new CommonView(200, "Profit formula fetched successfully", describe(client.getProfitFormula()));
    }

    @Override
    public CommonView saveFormula(String zone, String clientId, String formula, boolean recalculateOrders) {
        String normalized = formula == null || formula.isBlank() ? null : formula.trim();
        if (normalized != null) {
            evaluator.validate(normalized);
        }
        int recalculated = tx.run(() -> {
            Client client = requireClient(clientId);
            client.setProfitFormula(normalized);
            clientRepository.save(client);
            // The free-text formula only applies while no structured stock formula is saved: saving one here means
            // "use this", so the structured one is removed.
            mongo.remove(new Query(Criteria.where("clientId").is(client.getId())), DropshipProfitFormulaService.Scope.STOCK.collection());
            if (!recalculateOrders) {
                return 0;
            }
            List<SalesOrder> orders = orderRepository.findByClientId(clientId);
            for (SalesOrder order : orders) {
                profitCalculator.apply(order, client, stockLedger.estimatedUnitCost(order.getItemId()));
                order.setUpdatedDate(LocalDateTime.now());
            }
            orderRepository.saveAll(orders);
            return orders.size();
        });
        Map<String, Object> data = describe(normalized);
        data.put("recalculatedOrders", recalculated);
        String message = normalized == null ? "Profit formula reset to default" : "Profit formula saved";
        return new CommonView(200, message, data);
    }

    @Override
    public CommonView testFormula(String zone, String formula) {
        evaluator.validate(formula);
        ProfitInputs sample = ProfitFormulaEvaluator.sampleInputs();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("formula", formula.trim());
        data.put("sampleValues", sample);
        data.put("sampleResult", evaluator.evaluate(formula, sample));
        return new CommonView(200, "Profit formula is valid", data);
    }

    private Map<String, Object> describe(String formula) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("formula", ProfitFormulaEvaluator.effectiveFormula(formula));
        data.put("isDefault", formula == null || formula.isBlank());
        data.put("defaultFormula", ProfitFormulaEvaluator.DEFAULT_FORMULA);
        data.put("variables", ProfitFormulaEvaluator.VARIABLES);
        return data;
    }

    private Client requireClient(String clientId) {
        return clientRepository.findById(Objects.toString(clientId, ""))
                .orElseThrow(() -> BusinessException.notFound("Client not found"));
    }
}
