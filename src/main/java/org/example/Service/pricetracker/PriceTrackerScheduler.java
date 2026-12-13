package org.example.Service.pricetracker;

import org.example.entity.PriceSnapshot;
import org.example.entity.TrackedProduct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Every few minutes, checks the tracked products whose time has come (one at a time; the AliExpress gateway keeps
 * its own pace). A run handles at most {@code batch-size} products, the rest wait for the next run.
 * Nothing runs while no AliExpress account is connected — products simply stay due.
 */
@Component
public class PriceTrackerScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(PriceTrackerScheduler.class);

    private final PriceTrackerService service;
    private final boolean enabled;
    private final int batchSize;
    private boolean warnedNotConnected;

    public PriceTrackerScheduler(PriceTrackerService service,
                                 @Value("${app.price-tracker.enabled:true}") boolean enabled,
                                 @Value("${app.price-tracker.batch-size:40}") int batchSize) {
        this.service = service;
        this.enabled = enabled;
        this.batchSize = Math.max(1, batchSize);
    }

    @Scheduled(fixedDelayString = "${app.price-tracker.poll-ms:300000}", initialDelayString = "${app.price-tracker.initial-delay-ms:90000}")
    public void run() {
        if (!enabled) {
            return;
        }
        if (!service.aliExpressConnected()) {
            if (!warnedNotConnected) {
                LOG.warn("Price tracker paused: no AliExpress account is connected");
                warnedNotConnected = true;
            }
            return;
        }
        warnedNotConnected = false;
        int done = 0, failed = 0;
        for (int i = 0; i < batchSize; i++) {
            Optional<TrackedProduct> next;
            try {
                next = service.claimNextDue();
            } catch (Exception e) {
                LOG.error("Price tracker couldn't read due products", e);
                return;
            }
            if (next.isEmpty()) {
                break;
            }
            try {
                PriceTrackerService.Result r = service.check(next.get(), PriceSnapshot.Source.SCHEDULED);
                if ("error".equals(r.tone())) {
                    failed++;
                }
                done++;
            } catch (Exception e) {
                failed++;
                LOG.warn("Price check of tracker {} failed", next.get().getId(), e);
            }
        }
        if (done > 0) {
            LOG.info("Price tracker checked {} product(s), {} failed", done, failed);
        }
    }
}
