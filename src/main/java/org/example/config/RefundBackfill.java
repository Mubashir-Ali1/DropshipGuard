package org.example.config;

import lombok.RequiredArgsConstructor;
import org.example.Service.profit.ProfitCalculator;
import org.example.entity.BatchAllocation;
import org.example.entity.OrderRefund;
import org.example.entity.OrderStatusChange;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.enums.RefundType;
import org.example.repository.ClientRepository;
import org.example.repository.SalesOrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Orders refunded before refunds were tracked put every unit back into stock and had no refund record, so they
 * dropped out of profit entirely. This gives each one a full-refund record matching what happened (all units back,
 * no return label, no fee credit) so the loss (fees and shipping) shows up. Users can then correct the amounts.
 * Runs once per order: orders that already have a refund record are skipped.
 */
@Component
@Order(20)
@RequiredArgsConstructor
public class RefundBackfill implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(RefundBackfill.class);

    private final SalesOrderRepository orderRepository;
    private final ClientRepository clientRepository;
    private final ProfitCalculator profitCalculator;

    @Override
    public void run(ApplicationArguments args) {
        try {
            int filled = 0;
            for (SalesOrder o : orderRepository.findByStatusAndRefundIsNull(OrderStatus.REFUNDED)) {
                OrderRefund r = new OrderRefund();
                r.setType(RefundType.FULL);
                r.setAmount(o.getSalePrice() == null ? BigDecimal.ZERO : o.getSalePrice());
                boolean shipped = o.getStatusHistory() != null && o.getStatusHistory().stream()
                        .anyMatch(h -> h.getStatus() != null && h.getStatus().hasShipped());
                r.setItemReturned(shipped);
                List<BatchAllocation> back = new ArrayList<>();
                if (o.getAllocations() != null) {
                    o.getAllocations().forEach(a -> back.add(new BatchAllocation(a.getBatchId(), a.getBatchNumber(), a.getQty(), a.getUnitCost())));
                }
                int qty = o.allocatedQty();
                r.setRestocked(back);
                r.setQtyRestocked(qty);
                r.setQtyReturned(shipped ? qty : 0);
                r.setQtyWrittenOff(0);
                r.setReturnShippingCost(BigDecimal.ZERO);
                r.setEbayFeeCredit(BigDecimal.ZERO);
                r.setRefundDate(refundedOn(o));
                r.setAutoFilled(true);
                r.setNote("Added automatically for an order refunded before refunds were tracked. Add the return label and any marketplace fee credit.");
                r.setRecordedAt(LocalDateTime.now());
                r.setUpdatedAt(r.getRecordedAt());
                o.setRefund(r);
                profitCalculator.apply(o, o.getClientId() == null ? null : clientRepository.findById(o.getClientId()).orElse(null), BigDecimal.ZERO);
                orderRepository.save(o);
                filled++;
            }
            if (filled > 0) {
                LOG.info("Added refund records to {} order(s) refunded before refunds were tracked", filled);
            }
        } catch (Exception ex) {
            LOG.error("Refund backfill failed; refunded orders keep working but old ones may be missing from profit", ex);
        }
    }

    private static LocalDate refundedOn(SalesOrder o) {
        if (o.getStatusHistory() != null) {
            for (int i = o.getStatusHistory().size() - 1; i >= 0; i--) {
                OrderStatusChange h = o.getStatusHistory().get(i);
                if (h.getStatus() == OrderStatus.REFUNDED && h.getChangedAt() != null) {
                    return h.getChangedAt().toLocalDate();
                }
            }
        }
        return o.getUpdatedDate() != null ? o.getUpdatedDate().toLocalDate() : LocalDate.now();
    }
}
