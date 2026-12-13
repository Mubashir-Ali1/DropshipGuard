package org.example.Service.stock;

import lombok.RequiredArgsConstructor;
import org.example.Util.StringUtils;
import org.example.entity.Client;
import org.example.entity.StockBatch;
import org.example.entity.StockSnapshot;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.example.repository.StockBatchRepository;
import org.example.repository.StockSnapshotRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Records each client's stock (units and value) once a day, plus once at startup so a freshly started
 * server has today's figure. Re-running on the same day just updates that day's snapshot.
 * Only items costed in the client's currency are counted, matching the dashboard.
 */
@Component
@RequiredArgsConstructor
public class StockSnapshotService {

    private static final Logger LOG = LoggerFactory.getLogger(StockSnapshotService.class);

    private final ClientRepository clientRepository;
    private final ItemRepository itemRepository;
    private final StockBatchRepository batchRepository;
    private final StockSnapshotRepository snapshotRepository;

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        snapshotAll();
    }

    /** Just before midnight, so the snapshot is the day's closing stock. */
    @Scheduled(cron = "${app.stock.snapshot.cron:0 55 23 * * *}")
    public void daily() {
        snapshotAll();
    }

    public void snapshotAll() {
        LocalDate today = LocalDate.now();
        int done = 0;
        for (Client client : clientRepository.findAll()) {
            try {
                snapshot(client, today);
                done++;
            } catch (Exception ex) {
                LOG.warn("Stock snapshot failed for client {}: {}", client.getId(), ex.getMessage());
            }
        }
        LOG.info("Stock snapshots taken for {} client(s)", done);
    }

    public StockSnapshot snapshot(Client client, LocalDate date) {
        String currency = currencyOf(client);
        Map<String, String> itemCurrency = itemRepository.findByClientId(client.getId()).stream()
                .collect(Collectors.toMap(i -> i.getId(), i -> StringUtils.isNullOrEmpty(i.getCurrencyType()) ? currency : i.getCurrencyType(),
                        (a, b) -> a));
        int units = 0;
        BigDecimal value = BigDecimal.ZERO;
        for (StockBatch b : batchRepository.findByClientId(client.getId())) {
            int left = b.getQtyRemaining() == null ? 0 : b.getQtyRemaining();
            if (left <= 0 || !currency.equalsIgnoreCase(itemCurrency.getOrDefault(b.getItemId(), currency))) {
                continue;
            }
            units += left;
            value = value.add(b.landedUnitCost().multiply(BigDecimal.valueOf(left)));
        }
        StockSnapshot s = snapshotRepository.findByClientIdAndDate(client.getId(), date).orElseGet(StockSnapshot::new);
        s.setClientId(client.getId());
        s.setDate(date);
        s.setUnits(units);
        s.setValue(value.setScale(2, RoundingMode.HALF_UP));
        s.setCurrency(currency);
        s.setTakenAt(LocalDateTime.now());
        return snapshotRepository.save(s);
    }

    public static String currencyOf(Client client) {
        return StringUtils.isNullOrEmpty(client.getClientCurrency()) ? "USD" : client.getClientCurrency().trim().toUpperCase();
    }
}
