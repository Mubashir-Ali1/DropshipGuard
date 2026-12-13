package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.StockService;
import org.example.Service.stock.StockLedger;
import org.example.Util.StringUtils;
import org.example.bean.requests.AddBatchReqParam;
import org.example.bean.response.BatchView;
import org.example.bean.response.ItemStockView;
import org.example.bean.response.StockSummaryView;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.TransactionRunner;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.entity.PurchaseOrder;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.SalesOrder;
import org.example.entity.StockAlert;
import org.example.entity.StockBatch;
import org.example.enums.BatchStatus;
import org.example.enums.PurchaseOrderStatus;
import org.example.enums.StockStatus;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.example.repository.PurchaseOrderRepository;
import org.example.repository.SalesOrderRepository;
import org.example.repository.StockAlertRepository;
import org.example.repository.StockBatchRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StockServiceImpl implements StockService {

    private final StockBatchRepository batchRepository;
    private final ItemRepository itemRepository;
    private final ClientRepository clientRepository;
    private final SalesOrderRepository orderRepository;
    private final StockAlertRepository alertRepository;
    private final PurchaseOrderRepository poRepository;
    private final StockLedger stockLedger;
    private final TransactionRunner tx;

    // ---------------------------------------------------------------- batches

    @Override
    public CommonView addBatch(String zone, AddBatchReqParam req) {
        if (StringUtils.isNullOrEmpty(req.getItemId())) {
            throw BusinessException.badRequest("itemId is required");
        }
        StockBatch saved = tx.run(() -> {
            Item item = requireItem(req.getItemId());
            Client client = clientRepository.findById(item.getClientId()).orElse(null);
            return createBatchInTransaction(item, client, req);
        });
        // Re-read: filling waiting orders may have used part of the new batch.
        StockBatch current = batchRepository.findById(saved.getId()).orElse(saved);
        int usedForWaiting = current.qtySold();
        String message = usedForWaiting > 0
                ? "Batch #" + current.getBatchNumber() + " added. " + usedForWaiting
                  + " unit(s) went straight to orders that were waiting for stock"
                : "Batch #" + current.getBatchNumber() + " added successfully";
        return new CommonView(200, message, BatchView.of(current));
    }

    @Override
    public StockBatch createBatchInTransaction(Item item, Client client, AddBatchReqParam req) {
        validateBatch(req.getQtyPurchased(), req.getItemCost(), req.getExtraCost());
        validatePurchaseDate(req.getPurchaseDate());
        req.setCurrencyType(normalizeCurrency(req.getCurrencyType()));
        int nextNumber = batchRepository.findTopByItemIdOrderByBatchNumberDesc(item.getId())
                .map(b -> b.getBatchNumber() + 1).orElse(1);

        StockBatch batch = new StockBatch();
        batch.setClientId(item.getClientId());
        batch.setItemId(item.getId());
        batch.setBatchNumber(nextNumber);
        batch.setPurchaseDate(req.getPurchaseDate() != null ? req.getPurchaseDate() : LocalDate.now());
        batch.setQtyPurchased(req.getQtyPurchased());
        batch.setQtyRemaining(req.getQtyPurchased());
        batch.setItemCost(req.getItemCost());
        batch.setExtraCost(req.getExtraCost() == null ? BigDecimal.ZERO : req.getExtraCost());
        batch.setCurrencyType(firstNonBlank(req.getCurrencyType(), item.getCurrencyType(),
                client == null ? null : client.getClientCurrency()));
        batch.setSupplierRef(req.getSupplierRef());
        batch.setNotes(req.getNotes());
        batch.setStatus(BatchStatus.ACTIVE);
        batch.setCreatedDate(LocalDateTime.now());
        batch.setUpdatedDate(batch.getCreatedDate());
        StockBatch saved = batchRepository.save(batch);

        stockLedger.fillBackorders(item, client);
        return saved;
    }

    @Override
    public CommonView getBatchById(String zone, String batchId) {
        StockBatch batch = batchRepository.findById(batchId)
                .orElseThrow(() -> BusinessException.notFound("Batch not found"));
        return new CommonView(200, "Batch fetched successfully", BatchView.of(batch));
    }

    @Override
    public CommonView getBatchesByItemId(String zone, String itemId) {
        requireItem(itemId);
        List<BatchView> batches = BatchView.ofItem(batchRepository.findByItemIdOrderByPurchaseDateAscBatchNumberAsc(itemId));
        return new CommonView(200, "Batches fetched successfully", batches);
    }

    @Override
    public CommonView updateBatch(String zone, String batchId, AddBatchReqParam req) {
        StockBatch updated = tx.run(() -> {
            StockBatch batch = batchRepository.findById(batchId)
                    .orElseThrow(() -> BusinessException.notFound("Batch not found"));
            if (batch.getPurchaseOrderId() != null) {
                return updateOrderBatchNotes(batch, req);
            }
            Integer newQty = req.getQtyPurchased() != null ? req.getQtyPurchased() : batch.getQtyPurchased();
            BigDecimal newCost = req.getItemCost() != null ? req.getItemCost() : batch.getItemCost();
            BigDecimal newExtra = req.getExtraCost() != null ? req.getExtraCost() : batch.getExtraCost();
            validateBatch(newQty, newCost, newExtra);
            validatePurchaseDate(req.getPurchaseDate());

            int sold = batch.qtySold();
            if (newQty < sold) {
                throw BusinessException.badRequest(sold + " unit(s) of this batch are already sold; quantity cannot be less than that");
            }
            BigDecimal oldLanded = batch.landedUnitCost();
            int oldRemaining = batch.getQtyRemaining();

            batch.setQtyPurchased(newQty);
            batch.setQtyRemaining(newQty - sold);
            batch.setStatus(batch.getQtyRemaining() > 0 ? BatchStatus.ACTIVE : BatchStatus.DEPLETED);
            batch.setItemCost(newCost);
            batch.setExtraCost(newExtra);
            String currency = normalizeCurrency(req.getCurrencyType());
            if (currency != null) {
                batch.setCurrencyType(currency);
            }
            if (req.getPurchaseDate() != null) {
                batch.setPurchaseDate(req.getPurchaseDate());
            }
            if (req.getSupplierRef() != null) {
                batch.setSupplierRef(req.getSupplierRef());
            }
            if (req.getNotes() != null) {
                batch.setNotes(req.getNotes());
            }
            batch.setUpdatedDate(LocalDateTime.now());
            StockBatch saved = batchRepository.save(batch); // @Version rejects the save if stock moved meanwhile

            Item item = requireItem(saved.getItemId());
            Client client = clientRepository.findById(item.getClientId()).orElse(null);
            if (saved.landedUnitCost().compareTo(oldLanded) != 0) {
                stockLedger.repriceBatch(saved, client);
            }
            if (saved.getQtyRemaining() > oldRemaining) {
                stockLedger.fillBackorders(item, client);
            }
            return saved;
        });
        StockBatch current = batchRepository.findById(updated.getId()).orElse(updated);
        return new CommonView(200, "Batch updated successfully", BatchView.of(current));
    }

    @Override
    public CommonView deleteBatch(String zone, String batchId) {
        tx.run(() -> {
            StockBatch batch = batchRepository.findById(batchId)
                    .orElseThrow(() -> BusinessException.notFound("Batch not found"));
            if (batch.getPurchaseOrderId() != null) {
                throw BusinessException.conflict("Batch #" + batch.getBatchNumber() + " came from purchase order "
                        + batch.getPurchaseOrderCode() + ". Set its good units to 0 there, or undo that order's receipt.");
            }
            if (batch.qtySold() > 0) {
                throw BusinessException.conflict(batch.qtySold() + " unit(s) of this batch are already sold; it cannot be deleted. Reduce its quantity instead.");
            }
            if (!orderRepository.findByAllocationsBatchId(batchId).isEmpty()) {
                throw BusinessException.conflict("Orders refer to this batch; it cannot be deleted");
            }
            batchRepository.delete(batch);
            return null;
        });
        return new CommonView(200, "Batch deleted successfully");
    }

    /**
     * A batch from a purchase order gets its quantity, cost and date from that order (shipping is split across
     * the whole order), so here only notes can change. Anything else is refused with a pointer to the order.
     */
    private StockBatch updateOrderBatchNotes(StockBatch batch, AddBatchReqParam req) {
        boolean qtyChanged = req.getQtyPurchased() != null && !req.getQtyPurchased().equals(batch.getQtyPurchased());
        boolean costChanged = req.getItemCost() != null && (batch.getItemCost() == null || req.getItemCost().compareTo(batch.getItemCost()) != 0);
        boolean extraChanged = req.getExtraCost() != null
                && req.getExtraCost().compareTo(batch.getExtraCost() == null ? BigDecimal.ZERO : batch.getExtraCost()) != 0;
        boolean dateChanged = req.getPurchaseDate() != null && !req.getPurchaseDate().equals(batch.getPurchaseDate());
        String currency = normalizeCurrency(req.getCurrencyType());
        boolean currencyChanged = currency != null && !currency.equals(batch.getCurrencyType());
        if (qtyChanged || costChanged || extraChanged || dateChanged || currencyChanged) {
            throw BusinessException.badRequest("Batch #" + batch.getBatchNumber() + " came from purchase order "
                    + batch.getPurchaseOrderCode() + ". Change its quantity, cost or date on that order so shipping stays split correctly.");
        }
        if (req.getNotes() != null) {
            batch.setNotes(req.getNotes());
        }
        batch.setUpdatedDate(LocalDateTime.now());
        return batchRepository.save(batch);
    }

    // ---------------------------------------------------------------- summary

    @Override
    public CommonView getStockSummary(String zone, String clientId) {
        Client client = clientRepository.findById(Objects.toString(clientId, ""))
                .orElseThrow(() -> BusinessException.notFound("Client not found"));
        List<ItemStockView> views = buildViews(itemRepository.findByClientId(clientId));

        StockSummaryView summary = new StockSummaryView();
        summary.setClientId(clientId);
        summary.setCurrency(client.getClientCurrency());
        summary.setBackorderedUnits(views.stream().mapToInt(ItemStockView::getBackorderedQty).sum());
        summary.setUnreadAlerts((int) alertRepository.countByClientIdAndReadFalse(clientId));
        summary.setItemCount(views.size());
        summary.setTotalQtyRemaining(views.stream().mapToInt(ItemStockView::getQtyRemaining).sum());
        summary.setTotalStockValue(views.stream().map(ItemStockView::getStockValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP));
        summary.setLowStockItems(count(views, StockStatus.LOW_STOCK));
        summary.setOutOfStockItems(count(views, StockStatus.OUT_OF_STOCK));
        summary.setOversoldItems(count(views, StockStatus.OVERSOLD));
        List<PurchaseOrder> open = poRepository.findByClientIdAndStatusInOrderByOrderDateDescPoNumberDesc(clientId, PurchaseOrderStatus.OPEN);
        LocalDate today = LocalDate.now();
        summary.setOpenPurchaseOrders(open.size());
        summary.setLatePurchaseOrders((int) open.stream()
                .filter(p -> p.getExpectedDate() != null && p.getExpectedDate().isBefore(today)).count());
        summary.setIncomingUnits(open.stream().flatMap(p -> p.getLines().stream())
                .mapToInt(l -> nz(l.getQtyOrdered())).sum());
        summary.setItems(views);
        return new CommonView(200, "Stock summary fetched successfully", summary);
    }

    @Override
    public List<ItemStockView> buildViews(List<Item> items) {
        if (items.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> ids = items.stream().map(Item::getId).toList();
        Map<String, List<StockBatch>> batchesByItem = batchRepository.findByItemIdIn(ids).stream()
                .collect(Collectors.groupingBy(StockBatch::getItemId));
        Map<String, Integer> backorders = orderRepository
                .findByItemIdInAndShortageQtyGreaterThanAndStatusNotIn(ids, 0, StockLedger.TERMINAL).stream()
                .collect(Collectors.groupingBy(SalesOrder::getItemId, Collectors.summingInt(SalesOrder::getShortageQty)));
        Map<String, Integer> incoming = new HashMap<>();
        Map<String, LocalDate> nextExpected = new HashMap<>();
        for (PurchaseOrder po : poRepository.findByLinesItemIdInAndStatusIn(ids, PurchaseOrderStatus.OPEN)) {
            for (PurchaseOrderLine line : po.getLines()) {
                incoming.merge(line.getItemId(), nz(line.getQtyOrdered()), Integer::sum);
                if (po.getExpectedDate() != null) {
                    nextExpected.merge(line.getItemId(), po.getExpectedDate(), (a, b) -> a.isBefore(b) ? a : b);
                }
            }
        }
        Map<String, Integer> damagedQty = new HashMap<>();
        Map<String, Integer> damagedSellableQty = new HashMap<>();
        Map<String, BigDecimal> damagedValue = new HashMap<>();
        for (PurchaseOrder po : poRepository.findByLinesItemIdInAndStatusIn(ids, List.of(PurchaseOrderStatus.RECEIVED))) {
            for (PurchaseOrderLine line : po.getLines()) {
                int written = nz(line.getQtyDamaged());
                damagedQty.merge(line.getItemId(), written, Integer::sum);
                damagedSellableQty.merge(line.getItemId(), nz(line.getQtyDamagedSellable()), Integer::sum);
                BigDecimal unit = line.getUnitCost() == null ? BigDecimal.ZERO : line.getUnitCost();
                damagedValue.merge(line.getItemId(), unit.multiply(BigDecimal.valueOf(written)), BigDecimal::add);
            }
        }

        List<ItemStockView> views = new ArrayList<>();
        for (Item item : items) {
            List<StockBatch> batches = batchesByItem.getOrDefault(item.getId(), List.of());
            ItemStockView view = new ItemStockView();
            view.setItem(item);
            view.setTotalPurchased(batches.stream().mapToInt(b -> nz(b.getQtyPurchased())).sum());
            view.setQtyRemaining(batches.stream().mapToInt(b -> nz(b.getQtyRemaining())).sum());
            view.setQtySold(batches.stream().mapToInt(StockBatch::qtySold).sum());
            view.setBackorderedQty(backorders.getOrDefault(item.getId(), 0));
            view.setIncomingQty(incoming.getOrDefault(item.getId(), 0));
            view.setNextExpectedDate(nextExpected.get(item.getId()));
            view.setDamagedQty(damagedQty.getOrDefault(item.getId(), 0));
            view.setDamagedSellableQty(damagedSellableQty.getOrDefault(item.getId(), 0));
            view.setDamagedValue(damagedValue.getOrDefault(item.getId(), BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP));
            view.setStockValue(batches.stream()
                    .map(b -> b.landedUnitCost().multiply(BigDecimal.valueOf(nz(b.getQtyRemaining()))))
                    .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP));
            view.setBatchCount(batches.size());
            view.setActiveBatchCount((int) batches.stream().filter(b -> nz(b.getQtyRemaining()) > 0).count());
            fillCostAndFifoFields(view, batches);
            view.setStockStatus(stockStatus(view.getQtyRemaining(), view.getBackorderedQty(), item.getLowStockThreshold()));
            views.add(view);
        }
        views.sort(Comparator.comparing(v -> Objects.toString(v.getItem().getItemTitle(), "")));
        return views;
    }

    private static void fillCostAndFifoFields(ItemStockView view, List<StockBatch> batches) {
        if (batches.isEmpty()) {
            view.setAverageUnitCost(BigDecimal.ZERO);
            view.setLatestUnitCost(BigDecimal.ZERO);
            return;
        }
        List<StockBatch> fifo = batches.stream()
                .sorted(Comparator.comparing(StockBatch::getPurchaseDate, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(StockBatch::getBatchNumber, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        StockBatch latest = batches.stream()
                .max(Comparator.comparing(StockBatch::getBatchNumber, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElse(fifo.get(fifo.size() - 1));
        view.setLatestUnitCost(latest.landedUnitCost().setScale(2, RoundingMode.HALF_UP));
        view.setLastPurchaseDate(fifo.get(fifo.size() - 1).getPurchaseDate());
        view.setSellingBatchNumber(fifo.stream().filter(b -> nz(b.getQtyRemaining()) > 0)
                .map(StockBatch::getBatchNumber).findFirst().orElse(null));
        view.setAverageUnitCost(view.getQtyRemaining() > 0
                ? view.getStockValue().divide(BigDecimal.valueOf(view.getQtyRemaining()), 2, RoundingMode.HALF_UP)
                : view.getLatestUnitCost());
        view.setSellThroughPct(view.getTotalPurchased() > 0
                ? (int) Math.round(view.getQtySold() * 100.0 / view.getTotalPurchased()) : 0);
    }

    static StockStatus stockStatus(int remaining, int backordered, Integer threshold) {
        if (backordered > 0) {
            return StockStatus.OVERSOLD;
        }
        if (remaining <= 0) {
            return StockStatus.OUT_OF_STOCK;
        }
        if (threshold != null && threshold > 0 && remaining <= threshold) {
            return StockStatus.LOW_STOCK;
        }
        return StockStatus.IN_STOCK;
    }

    // ---------------------------------------------------------------- alerts

    @Override
    public CommonView getAlerts(String zone, String clientId, boolean unreadOnly) {
        List<StockAlert> alerts = unreadOnly
                ? alertRepository.findByClientIdAndReadFalseOrderByCreatedDateDesc(clientId)
                : alertRepository.findByClientIdOrderByCreatedDateDesc(clientId);
        return new CommonView(200, "Alerts fetched successfully", alerts);
    }

    @Override
    public CommonView markAlertRead(String zone, String alertId) {
        StockAlert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> BusinessException.notFound("Alert not found"));
        alert.setRead(true);
        return new CommonView(200, "Alert marked as read", alertRepository.save(alert));
    }

    @Override
    public CommonView markAllAlertsRead(String zone, String clientId) {
        List<StockAlert> unread = alertRepository.findByClientIdAndReadFalseOrderByCreatedDateDesc(clientId);
        unread.forEach(a -> a.setRead(true));
        alertRepository.saveAll(unread);
        return new CommonView(200, unread.size() + " alert(s) marked as read");
    }

    // ---------------------------------------------------------------- helpers

    private Item requireItem(String itemId) {
        return itemRepository.findById(itemId).orElseThrow(() -> BusinessException.notFound("Item not found"));
    }

    private void requireClient(String clientId) {
        if (StringUtils.isNullOrEmpty(clientId) || !clientRepository.existsById(clientId)) {
            throw BusinessException.notFound("Client not found");
        }
    }

    private static void validateBatch(Integer qty, BigDecimal cost, BigDecimal extra) {
        if (qty == null || qty <= 0) {
            throw BusinessException.badRequest("Batch quantity must be greater than 0");
        }
        if (cost == null || cost.signum() < 0) {
            throw BusinessException.badRequest("itemCost is required and cannot be negative");
        }
        if (extra != null && extra.signum() < 0) {
            throw BusinessException.badRequest("extraCost cannot be negative");
        }
    }

    private static void validatePurchaseDate(LocalDate date) {
        // One day of slack so a user ahead of the server's time zone can still pick "today".
        if (date != null && date.isAfter(LocalDate.now().plusDays(1))) {
            throw BusinessException.badRequest("Purchase date cannot be in the future");
        }
    }

    /** "usd " -> "USD". Null when blank. Rejects anything that is not a 3-letter code. */
    static String normalizeCurrency(String currency) {
        if (StringUtils.isNullOrEmpty(currency)) {
            return null;
        }
        String code = currency.trim().toUpperCase();
        if (!code.matches("[A-Z]{3}")) {
            throw BusinessException.badRequest("Currency must be a 3-letter code such as USD, GBP or EUR");
        }
        return code;
    }

    private static int count(List<ItemStockView> views, StockStatus status) {
        return (int) views.stream().filter(v -> v.getStockStatus() == status).count();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (!StringUtils.isNullOrEmpty(v)) {
                return v;
            }
        }
        return null;
    }
}
