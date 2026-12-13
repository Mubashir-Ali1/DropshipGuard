package org.example.Service.reorder;

import lombok.RequiredArgsConstructor;
import org.example.Service.ReorderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Raises REORDER alerts:
 * - right after a sale takes stock (once that change is committed), for that item;
 * - once a day for every item, because time passing alone can make an item due (delivery time vs stock left).
 * Alerts never block or fail the sale itself.
 */
@Component
@RequiredArgsConstructor
public class ReorderAlertScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(ReorderAlertScheduler.class);

    private final ReorderService reorderService;

    @Value("${app.reorder.alerts.enabled:true}")
    private boolean enabled;

    @Async
    @TransactionalEventListener(fallbackExecution = true)
    public void onStockDown(ReorderCheckEvent event) {
        if (!enabled) {
            return;
        }
        try {
            reorderService.checkItem(event.itemId());
        } catch (Exception ex) {
            LOG.warn("Reorder check failed for item {}: {}", event.itemId(), ex.getMessage());
        }
    }

    @Scheduled(cron = "${app.reorder.alerts.cron:0 0 8 * * *}")
    public void daily() {
        if (!enabled) {
            return;
        }
        try {
            reorderService.checkAllClients();
        } catch (Exception ex) {
            LOG.error("Daily reorder check failed", ex);
        }
    }
}
