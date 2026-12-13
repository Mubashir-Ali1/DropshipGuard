package org.example.Service.stock;

import lombok.RequiredArgsConstructor;
import org.example.Service.profit.ProfitCalculator;
import org.example.Service.reorder.ReorderCheckEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.example.entity.BatchAllocation;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.entity.SalesOrder;
import org.example.entity.StockBatch;
import org.example.enums.BatchStatus;
import org.example.enums.OrderStatus;
import org.example.repository.SalesOrderRepository;
import org.example.repository.StockBatchRepository;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * The only place that moves stock in or out of batches. Every method must run inside a transaction
 * (see TransactionRunner) so that batch quantities and orders always change together.
 */
@Component
@RequiredArgsConstructor
public class StockLedger {

    public static final Set<OrderStatus> TERMINAL = EnumSet.of(OrderStatus.CANCELLED, OrderStatus.REFUNDED);

    private final MongoTemplate mongoTemplate;
    private final StockBatchRepository batchRepository;
    private final SalesOrderRepository orderRepository;
    private final StockAlertEvaluator alertEvaluator;
    private final ProfitCalculator profitCalculator;
    private final ApplicationEventPublisher eventPublisher;

    public List<StockBatch> fifoBatches(String itemId) {
        return batchRepository.findByItemIdAndQtyRemainingGreaterThanOrderByPurchaseDateAscBatchNumberAsc(itemId, 0);
    }

    public int availableQty(String itemId) {
        return fifoBatches(itemId).stream().mapToInt(StockBatch::getQtyRemaining).sum();
    }

    /** Cost used for units sold without stock: the most recent batch's landed cost, or zero if there is none. */
    public BigDecimal estimatedUnitCost(String itemId) {
        return batchRepository.findTopByItemIdOrderByBatchNumberDesc(itemId)
                .map(StockBatch::landedUnitCost)
                .orElse(BigDecimal.ZERO);
    }

    /**
     * Takes the order's quantity from the item's batches (oldest first). Units that are not in stock are
     * accepted and recorded as shortage. Fills allocations, shortage and profit on the order (does not save it).
     */
    public void allocate(SalesOrder order, Item item, Client client) {
        List<StockBatch> batches = fifoBatches(item.getId());
        int before = batches.stream().mapToInt(StockBatch::getQtyRemaining).sum();

        StockAllocator.Plan plan = StockAllocator.plan(batches, order.getQuantity());
        order.setAllocations(apply(plan));
        order.setShortageQty(plan.shortage());
        order.setStockReleased(false);
        profitCalculator.apply(order, client, estimatedUnitCost(item.getId()));

        alertEvaluator.evaluate(item, before, before - plan.allocated(), plan.shortage());
        // Checked after commit, outside this transaction; a failure there never affects the sale.
        eventPublisher.publishEvent(new ReorderCheckEvent(item.getId()));
    }

    /** Puts every allocated unit of the order back into the batch it came from and clears its shortage. */
    public void release(SalesOrder order) {
        if (order.getAllocations() != null) {
            for (BatchAllocation a : order.getAllocations()) {
                restore(a.getBatchId(), a.getQty());
            }
        }
        order.setShortageQty(0);
        order.setStockReleased(true);
    }

    /**
     * Puts {@code qty} of the order's units back into the batches they came from (newest batch first, so the
     * oldest stock keeps selling first). Used for returns, where only some units may come back in good shape.
     * Returns where each unit went. Never puts back more than the order took from stock.
     */
    public List<BatchAllocation> restock(SalesOrder order, int qty) {
        List<BatchAllocation> back = new ArrayList<>();
        if (qty <= 0 || order.getAllocations() == null) {
            return back;
        }
        int left = qty;
        List<BatchAllocation> allocations = order.getAllocations();
        for (int i = allocations.size() - 1; i >= 0 && left > 0; i--) {
            BatchAllocation a = allocations.get(i);
            int take = Math.min(left, a.getQty() == null ? 0 : a.getQty());
            if (take <= 0) {
                continue;
            }
            restore(a.getBatchId(), take);
            back.add(new BatchAllocation(a.getBatchId(), a.getBatchNumber(), take, a.getUnitCost()));
            left -= take;
        }
        return back;
    }

    /** Units sold without stock that are no longer waiting (the order was refunded). */
    public void clearShortage(SalesOrder order) {
        order.setShortageQty(0);
        order.setStockReleased(true);
    }

    /**
     * After stock came in (new batch, cancelled order, larger batch), hands it to orders that were sold
     * without stock, oldest order first. Then re-checks alerts for the stock that is left.
     */
    public void fillBackorders(Item item, Client client) {
        List<SalesOrder> waiting = orderRepository
                .findByItemIdAndShortageQtyGreaterThanAndStatusNotInOrderByOrderDateAscCreatedDateAsc(item.getId(), 0, TERMINAL);
        if (waiting.isEmpty()) {
            return;
        }
        List<StockBatch> batches = fifoBatches(item.getId());
        int before = batches.stream().mapToInt(StockBatch::getQtyRemaining).sum();
        int used = 0;
        BigDecimal estimate = estimatedUnitCost(item.getId());

        for (SalesOrder order : waiting) {
            if (before - used <= 0) {
                break;
            }
            StockAllocator.Plan plan = StockAllocator.plan(batches, order.getShortageQty());
            if (plan.allocated() == 0) {
                break;
            }
            for (StockAllocator.Take take : plan.takes()) {
                take.batch().setQtyRemaining(take.batch().getQtyRemaining() - take.qty());
            }
            merge(order.getAllocations(), apply(plan));
            order.setShortageQty(plan.shortage());
            order.setUpdatedDate(LocalDateTime.now());
            profitCalculator.apply(order, client, estimate);
            orderRepository.save(order);
            used += plan.allocated();
        }
        if (used > 0) {
            alertEvaluator.evaluate(item, before, before - used, 0);
        }
    }

    /** Recalculates cost and profit of orders that took units from a batch whose cost was corrected. */
    public void repriceBatch(StockBatch batch, Client client) {
        BigDecimal unitCost = batch.landedUnitCost();
        BigDecimal estimate = estimatedUnitCost(batch.getItemId());
        for (SalesOrder order : orderRepository.findByAllocationsBatchId(batch.getId())) {
            order.getAllocations().stream()
                    .filter(a -> Objects.equals(a.getBatchId(), batch.getId()))
                    .forEach(a -> a.setUnitCost(unitCost));
            profitCalculator.apply(order, client, estimate);
            order.setUpdatedDate(LocalDateTime.now());
            orderRepository.save(order);
        }
    }

    private List<BatchAllocation> apply(StockAllocator.Plan plan) {
        List<BatchAllocation> allocations = new ArrayList<>();
        for (StockAllocator.Take take : plan.takes()) {
            StockBatch batch = take.batch();
            decrement(batch.getId(), take.qty());
            allocations.add(new BatchAllocation(batch.getId(), batch.getBatchNumber(), take.qty(), batch.landedUnitCost()));
        }
        return allocations;
    }

    /** Atomic: only succeeds if the batch still has enough units. A lost race is retried by TransactionRunner. */
    private void decrement(String batchId, int qty) {
        StockBatch updated = mongoTemplate.findAndModify(
                query(where("_id").is(batchId).and("qtyRemaining").gte(qty)),
                new Update().inc("qtyRemaining", -qty).inc("version", 1).set("updatedDate", LocalDateTime.now()),
                FindAndModifyOptions.options().returnNew(true),
                StockBatch.class);
        if (updated == null) {
            throw new OptimisticLockingFailureException("Batch " + batchId + " no longer has " + qty + " unit(s) available");
        }
        if (updated.getQtyRemaining() == 0) {
            mongoTemplate.updateFirst(query(where("_id").is(batchId)),
                    new Update().set("status", BatchStatus.DEPLETED).inc("version", 1), StockBatch.class);
        }
    }

    private void restore(String batchId, int qty) {
        if (qty <= 0) {
            return;
        }
        mongoTemplate.updateFirst(query(where("_id").is(batchId)),
                new Update().inc("qtyRemaining", qty).set("status", BatchStatus.ACTIVE)
                        .inc("version", 1).set("updatedDate", LocalDateTime.now()),
                StockBatch.class);
    }

    private static void merge(List<BatchAllocation> into, List<BatchAllocation> added) {
        for (BatchAllocation a : added) {
            BatchAllocation existing = into.stream()
                    .filter(e -> Objects.equals(e.getBatchId(), a.getBatchId()))
                    .findFirst().orElse(null);
            if (existing == null) {
                into.add(a);
            } else {
                existing.setQty(existing.getQty() + a.getQty());
            }
        }
    }
}
