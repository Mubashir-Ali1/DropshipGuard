package org.example.Service.stock;

import lombok.RequiredArgsConstructor;
import org.example.Service.notification.StockAlertCreatedEvent;
import org.example.entity.Item;
import org.example.entity.StockAlert;
import org.example.enums.StockAlertType;
import org.example.repository.StockAlertRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Decides whether a stock change deserves an alert. Alerts fire only when a line is crossed
 * (e.g. 6 -> 5 with threshold 5), so the user is not notified again on every later sale.
 */
@Component
@RequiredArgsConstructor
public class StockAlertEvaluator {

    private final StockAlertRepository alertRepository;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * @param before      units available before the change
     * @param after       units available after the change
     * @param newShortage units sold without stock by this change
     */
    public void evaluate(Item item, int before, int after, int newShortage) {
        StockAlertType type = decide(item.getLowStockThreshold(), before, after, newShortage);
        if (type == null) {
            return;
        }
        StockAlert alert = new StockAlert();
        alert.setClientId(item.getClientId());
        alert.setItemId(item.getId());
        alert.setItemNumber(item.getItemNumber());
        alert.setItemTitle(item.getItemTitle());
        alert.setType(type);
        alert.setRemainingQty(after);
        alert.setThreshold(item.getLowStockThreshold());
        alert.setShortageQty(newShortage);
        alert.setMessage(message(type, item, after, newShortage));
        alert.setCreatedDate(LocalDateTime.now());
        StockAlert saved = alertRepository.save(alert);
        // Email is sent only after the transaction commits (see StockAlertNotifier).
        eventPublisher.publishEvent(new StockAlertCreatedEvent(saved.getId()));
    }

    static StockAlertType decide(Integer threshold, int before, int after, int newShortage) {
        if (newShortage > 0) {
            return StockAlertType.OVERSOLD;
        }
        if (after <= 0 && before > 0) {
            return StockAlertType.OUT_OF_STOCK;
        }
        if (threshold != null && threshold > 0 && before > threshold && after <= threshold) {
            return StockAlertType.LOW_STOCK;
        }
        return null;
    }

    private static String message(StockAlertType type, Item item, int after, int shortage) {
        String name = item.getItemTitle() + " (" + item.getItemNumber() + ")";
        return switch (type) {
            case OVERSOLD -> name + " was sold " + shortage + " unit(s) more than in stock. Add a new batch to cover the waiting orders.";
            case OUT_OF_STOCK -> name + " is out of stock.";
            case LOW_STOCK -> "Only " + after + " unit(s) of " + name + " remaining (threshold " + item.getLowStockThreshold() + ").";
            case REORDER -> "Time to reorder " + name + ".";
        };
    }
}
