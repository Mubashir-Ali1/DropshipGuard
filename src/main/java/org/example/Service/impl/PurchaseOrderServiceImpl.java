package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.PurchaseOrderService;
import org.example.Service.stock.ShippingSplitter;
import org.example.Service.stock.StockLedger;
import org.example.Service.team.ActivityService;
import org.example.Service.team.TrashService;
import org.example.entity.TrashItem;
import org.example.Util.StringUtils;
import org.example.bean.requests.PurchaseOrderReqParam;
import org.example.bean.requests.PurchaseOrderStatusReqParam;
import org.example.bean.requests.ReceivePurchaseOrderReqParam;
import org.example.bean.response.PurchaseOrderView;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.TransactionRunner;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.entity.PurchaseOrder;
import org.example.entity.PurchaseOrderLine;
import org.example.entity.PurchaseStatusChange;
import org.example.entity.StockBatch;
import org.example.enums.BatchStatus;
import org.example.enums.PurchaseOrderStatus;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.example.repository.PurchaseOrderRepository;
import org.example.repository.SalesOrderRepository;
import org.example.repository.StockBatchRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PurchaseOrderServiceImpl implements PurchaseOrderService {

    private static final int MAX_LINES = 200;
    private static final int MAX_QTY = 1_000_000;

    private final PurchaseOrderRepository poRepository;
    private final ItemRepository itemRepository;
    private final ClientRepository clientRepository;
    private final StockBatchRepository batchRepository;
    private final SalesOrderRepository orderRepository;
    private final StockLedger stockLedger;
    private final TransactionRunner tx;
    private final org.example.Service.stock.StockPaybackService paybackService;
    private final TrashService trash;
    private final ActivityService activity;

    // ================================================================ create

    @Override
    public CommonView create(String zone, PurchaseOrderReqParam req) {
        PurchaseOrderStatus initial = req.getStatus() == null ? PurchaseOrderStatus.ORDERED : req.getStatus();
        if (initial == PurchaseOrderStatus.CANCELLED) {
            throw BusinessException.badRequest("A new purchase order cannot start as cancelled");
        }
        PurchaseOrder saved = tx.run(() -> {
            Client client = clientRepository.findById(Objects.toString(req.getClientId(), ""))
                    .orElseThrow(() -> BusinessException.notFound("Client not found"));
            PurchaseOrder po = new PurchaseOrder();
            po.setClientId(client.getId());
            applyHeader(po, req, client);
            po.setLines(buildLines(po, req.getLines(), client, List.of(), initial == PurchaseOrderStatus.RECEIVED));

            int next = poRepository.findTopByClientIdOrderByPoNumberDesc(client.getId())
                    .map(p -> p.getPoNumber() + 1).orElse(1);
            po.setPoNumber(next);
            po.setCode(String.format("PO-%04d", next));
            po.setStatus(initial);
            po.getStatusHistory().add(new PurchaseStatusChange(initial, LocalDateTime.now(),
                    initial == PurchaseOrderStatus.RECEIVED ? "Created as already received" : "Created"));
            po.setCreatedDate(LocalDateTime.now());
            po.setUpdatedDate(po.getCreatedDate());

            if (initial == PurchaseOrderStatus.RECEIVED) {
                po.setReceivedDate(validReceivedDate(req.getReceivedDate(), po.getOrderDate()));
                PurchaseOrder first = poRepository.save(po); // batches need the order id
                reconcileStock(first, client);
                return poRepository.save(first);
            }
            return poRepository.save(po);
        });
        activity.record(saved.getClientId(), ActivityService.PURCHASES, "ADDED", "Added purchase " + saved.getCode()
                + supplierPart(saved) + (initial == PurchaseOrderStatus.RECEIVED ? " (received)" : ""), saved.getId());
        PurchaseOrderView view = toView(saved);
        String message = initial == PurchaseOrderStatus.RECEIVED
                ? receiptMessage(view)
                : saved.getCode() + " saved. " + view.getTotalOrdered()
                  + " unit(s) are now incoming. Receive it when the parcel arrives.";
        return new CommonView(200, message, view);
    }

    // ================================================================ read

    @Override
    public CommonView getById(String zone, String id) {
        return new CommonView(200, "Purchase order fetched successfully", toView(require(id)));
    }

    @Override
    public CommonView getByClientId(String zone, String clientId, PurchaseOrderStatus status) {
        if (StringUtils.isNullOrEmpty(clientId) || !clientRepository.existsById(clientId)) {
            throw BusinessException.notFound("Client not found");
        }
        List<PurchaseOrder> orders = status == null
                ? poRepository.findByClientIdOrderByOrderDateDescPoNumberDesc(clientId)
                : poRepository.findByClientIdAndStatusInOrderByOrderDateDescPoNumberDesc(clientId, List.of(status));
        return new CommonView(200, "Purchase orders fetched successfully", toViews(orders));
    }

    @Override
    public CommonView getByItemId(String zone, String itemId) {
        return new CommonView(200, "Purchase orders fetched successfully",
                toViews(poRepository.findByLinesItemIdOrderByOrderDateDescPoNumberDesc(itemId)));
    }

    // ================================================================ update

    @Override
    public CommonView update(String zone, String id, PurchaseOrderReqParam req) {
        boolean[] corrected = {false};
        java.util.concurrent.atomic.AtomicReference<Map<String, String>> before = new java.util.concurrent.atomic.AtomicReference<>();
        PurchaseOrder saved = tx.run(() -> {
            PurchaseOrder po = require(id);
            before.set(snapshot(po));
            Client client = clientRepository.findById(po.getClientId())
                    .orElseThrow(() -> BusinessException.notFound("Client not found"));
            switch (po.getStatus()) {
                case CANCELLED -> throw BusinessException.conflict(
                        po.getCode() + " is cancelled. Reopen it before making changes.");
                case RECEIVED -> {
                    String currency = StockServiceImpl.normalizeCurrency(req.getCurrencyType());
                    if (currency != null && !currency.equals(po.getCurrencyType())) {
                        throw BusinessException.badRequest("The currency of a received order cannot change. Undo the receipt first.");
                    }
                    req.setCurrencyType(po.getCurrencyType());
                    applyHeader(po, req, client);
                    po.setReceivedDate(validReceivedDate(
                            req.getReceivedDate() != null ? req.getReceivedDate() : po.getReceivedDate(), po.getOrderDate()));
                    applyReceivedLineEdits(po, req.getLines());
                    reconcileStock(po, client);
                    corrected[0] = true;
                }
                default -> {
                    applyHeader(po, req, client);
                    po.setLines(buildLines(po, req.getLines(), client, po.getLines(), false));
                }
            }
            po.setUpdatedDate(LocalDateTime.now());
            return poRepository.save(po);
        });
        var changes = ActivityService.diff(before.get(), snapshot(saved));
        if (!changes.isEmpty()) {
            activity.record(saved.getClientId(), ActivityService.PURCHASES, "CHANGED", "Changed purchase " + saved.getCode(), changes, saved.getId());
        }
        PurchaseOrderView view = toView(saved);
        String message;
        if (corrected[0]) {
            message = saved.getCode() + " corrected. Stock and real costs updated.";
            if (view.getSoldUnits() > 0) {
                message += " Profit on " + view.getSoldUnits() + " sold unit(s) was recalculated.";
            }
        } else {
            message = saved.getCode() + " updated. Its " + view.getTotalOrdered() + " unit(s) are incoming.";
        }
        return new CommonView(200, message, view);
    }

    @Override
    public CommonView updateStatus(String zone, String id, PurchaseOrderStatusReqParam req) {
        PurchaseOrderStatus next = req == null ? null : req.getStatus();
        if (next == null) {
            throw BusinessException.badRequest("status is required");
        }
        if (next == PurchaseOrderStatus.RECEIVED) {
            throw BusinessException.badRequest("Use \"receive\" to record what arrived");
        }
        PurchaseOrder saved = tx.run(() -> {
            PurchaseOrder po = require(id);
            if (po.getStatus() == next) {
                throw BusinessException.badRequest(po.getCode() + " is already " + next.getLabel().toLowerCase());
            }
            if (po.getStatus() == PurchaseOrderStatus.RECEIVED) {
                throw BusinessException.conflict(po.getCode() + " is already received. Use \"undo receive\" to take its stock back out.");
            }
            if (!po.getStatus().canMoveTo(next)) {
                throw BusinessException.badRequest("Cannot change " + po.getCode() + " from "
                        + po.getStatus().getLabel() + " to " + next.getLabel());
            }
            po.setStatus(next);
            po.getStatusHistory().add(new PurchaseStatusChange(next, LocalDateTime.now(), trim(req.getNote(), 500)));
            po.setUpdatedDate(LocalDateTime.now());
            return poRepository.save(po);
        });
        activity.record(saved.getClientId(), ActivityService.PURCHASES, "STATUS", "Purchase " + saved.getCode() + " is now " + next.getLabel().toLowerCase(),
                saved.getId());
        String message = switch (next) {
            case IN_TRANSIT -> saved.getCode() + " marked as shipped. Its units are on the way.";
            case CANCELLED -> saved.getCode() + " cancelled. Nothing was added to stock.";
            default -> saved.getCode() + " is open again. Its units show as incoming.";
        };
        return new CommonView(200, message, toView(saved));
    }

    // ================================================================ receive

    @Override
    public CommonView receive(String zone, String id, ReceivePurchaseOrderReqParam req) {
        ReceivePurchaseOrderReqParam body = req == null ? new ReceivePurchaseOrderReqParam() : req;
        PurchaseOrder saved = tx.run(() -> {
            PurchaseOrder po = require(id);
            if (po.getStatus() == PurchaseOrderStatus.RECEIVED) {
                throw BusinessException.conflict(po.getCode() + " is already received. Edit it to correct the quantities.");
            }
            if (po.getStatus() == PurchaseOrderStatus.CANCELLED) {
                throw BusinessException.conflict(po.getCode() + " is cancelled. Reopen it before receiving.");
            }
            Client client = clientRepository.findById(po.getClientId())
                    .orElseThrow(() -> BusinessException.notFound("Client not found"));
            if (body.getShippingCost() != null) {
                po.setShippingCost(validShipping(body.getShippingCost()));
            }
            po.setReceivedDate(validReceivedDate(body.getReceivedDate(), po.getOrderDate()));

            Map<String, ReceivePurchaseOrderReqParam.Line> byLine = new HashMap<>();
            for (ReceivePurchaseOrderReqParam.Line l : body.getLines() == null ? List.<ReceivePurchaseOrderReqParam.Line>of() : body.getLines()) {
                if (l == null || StringUtils.isNullOrEmpty(l.getLineId())) {
                    throw BusinessException.badRequest("Every received line needs its lineId");
                }
                if (byLine.put(l.getLineId(), l) != null) {
                    throw BusinessException.badRequest("A line was sent twice");
                }
            }
            Set<String> known = po.getLines().stream().map(PurchaseOrderLine::getLineId).collect(Collectors.toSet());
            if (!known.containsAll(byLine.keySet())) {
                throw BusinessException.badRequest("Some lines do not belong to " + po.getCode() + ". Reload and try again.");
            }
            for (PurchaseOrderLine line : po.getLines()) {
                ReceivePurchaseOrderReqParam.Line r = byLine.get(line.getLineId());
                Integer good = r == null || r.getQtyReceived() == null ? line.getQtyOrdered() : r.getQtyReceived();
                Integer sellable = r == null || r.getQtyDamagedSellable() == null ? 0 : r.getQtyDamagedSellable();
                Integer damaged = r == null || r.getQtyDamaged() == null ? 0 : r.getQtyDamaged();
                setReceipt(line, good, sellable, damaged, r == null ? null : r.getDamageNote());
            }

            po.setStatus(PurchaseOrderStatus.RECEIVED);
            po.getStatusHistory().add(new PurchaseStatusChange(PurchaseOrderStatus.RECEIVED, LocalDateTime.now(), null));
            reconcileStock(po, client);
            po.setUpdatedDate(LocalDateTime.now());
            return poRepository.save(po);
        });
        activity.record(saved.getClientId(), ActivityService.PURCHASES, "RECEIVED", "Received purchase " + saved.getCode(), saved.getId());
        PurchaseOrderView view = toView(saved);
        return new CommonView(200, receiptMessage(view), view);
    }

    @Override
    public CommonView undoReceive(String zone, String id) {
        PurchaseOrder saved = tx.run(() -> {
            PurchaseOrder po = require(id);
            if (po.getStatus() != PurchaseOrderStatus.RECEIVED) {
                throw BusinessException.conflict(po.getCode() + " has not been received");
            }
            removeBatches(po, "undo the receipt");
            po.setStatus(PurchaseOrderStatus.IN_TRANSIT);
            po.setReceivedDate(null);
            po.getStatusHistory().add(new PurchaseStatusChange(PurchaseOrderStatus.IN_TRANSIT, LocalDateTime.now(),
                    "Receipt undone; stock taken back out"));
            po.setUpdatedDate(LocalDateTime.now());
            return poRepository.save(po);
        });
        activity.record(saved.getClientId(), ActivityService.PURCHASES, "STATUS", "Undid the receipt of purchase " + saved.getCode(), saved.getId());
        return new CommonView(200, "Receive undone. " + saved.getCode() + " is in transit again and its units are incoming.",
                toView(saved));
    }

    @Override
    public CommonView delete(String zone, String id) {
        PurchaseOrder gone = tx.run(() -> {
            PurchaseOrder po = require(id);
            trash.put(TrashItem.PURCHASE, po.getClientId(), "Purchase " + po.getCode(), detail(po), po);
            if (po.getStatus() == PurchaseOrderStatus.RECEIVED) {
                removeBatches(po, "delete it");
            }
            poRepository.delete(po);
            return po;
        });
        activity.record(gone.getClientId(), ActivityService.PURCHASES, "DELETED", "Deleted purchase " + gone.getCode()
                + supplierPart(gone) + " (moved to Trash)", gone.getId());
        return new CommonView(200, "Purchase " + gone.getCode() + " moved to the Trash (kept 30 days)");
    }

    @Override
    public CommonView deleteMany(String zone, String clientId, List<String> ids) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        Client client = clientRepository.findById(clientId.trim())
                .orElseThrow(() -> BusinessException.notFound("This client doesn't exist any more. Pick another client."));
        List<PurchaseOrder> gone = tx.run(() -> {
            // Only this client's purchases; ones already deleted elsewhere are skipped.
            List<PurchaseOrder> found = new ArrayList<>();
            poRepository.findAllById(ids).forEach(po -> {
                if (client.getId().equals(po.getClientId())) {
                    found.add(po);
                }
            });
            // Check them all first, so one that sold stock stops the whole batch before anything changes.
            for (PurchaseOrder po : found) {
                if (po.getStatus() != PurchaseOrderStatus.RECEIVED) {
                    continue;
                }
                try {
                    for (PurchaseOrderLine line : po.getLines()) {
                        if (line.getBatchId() != null) {
                            batchRepository.findById(line.getBatchId()).ifPresent(b -> ensureUnsold(b, line, "delete it"));
                        }
                    }
                } catch (BusinessException e) {
                    throw new BusinessException(e.getCode(), "Purchase " + po.getCode() + ": " + e.getMessage() + " Nothing was deleted.");
                }
            }
            for (PurchaseOrder po : found) {
                trash.put(TrashItem.PURCHASE, po.getClientId(), "Purchase " + po.getCode(), detail(po), po);
                if (po.getStatus() == PurchaseOrderStatus.RECEIVED) {
                    removeBatches(po, "delete it");
                }
                poRepository.delete(po);
            }
            return found;
        });
        for (PurchaseOrder po : gone) {
            activity.record(po.getClientId(), ActivityService.PURCHASES, "DELETED", "Deleted purchase " + po.getCode()
                    + supplierPart(po) + " (moved to Trash)", po.getId());
        }
        int n = gone.size();
        boolean anyReceived = gone.stream().anyMatch(po -> po.getStatus() == PurchaseOrderStatus.RECEIVED);
        return new CommonView(200, n + " purchase" + (n == 1 ? "" : "s") + " moved to the Trash (kept 30 days)"
                + (anyReceived ? ". The units of received ones were taken out of stock" : ""),
                Map.of("purchasesDeleted", n));
    }

    @Override
    public PurchaseOrder restoreFromTrash(PurchaseOrder po) {
        PurchaseOrder back = tx.run(() -> {
            Client client = po.getClientId() == null ? null : clientRepository.findById(po.getClientId()).orElse(null);
            if (client == null) {
                throw BusinessException.conflict("Its client was deleted, so it can't come back.");
            }
            if (po.getId() != null && poRepository.existsById(po.getId())) {
                throw BusinessException.conflict("Purchase " + po.getCode() + " is already back.");
            }
            for (PurchaseOrderLine line : po.getLines()) {
                if (line.getItemId() == null || !itemRepository.existsById(line.getItemId())) {
                    throw BusinessException.conflict("\"" + line.getItemTitle() + "\" on " + po.getCode()
                            + " was deleted from the items, so this purchase can't come back. Add it again.");
                }
                // The batches went when it was deleted: a received purchase makes new ones below.
                line.setBatchId(null);
                line.setBatchNumber(null);
            }
            if (po.getPoNumber() == null || poRepository.existsByClientIdAndPoNumber(client.getId(), po.getPoNumber())) {
                int next = poRepository.findTopByClientIdOrderByPoNumberDesc(client.getId()).map(p -> p.getPoNumber() + 1).orElse(1);
                po.setPoNumber(next);
                po.setCode(String.format("PO-%04d", next));
            }
            po.setVersion(null);
            po.setUpdatedDate(LocalDateTime.now());
            po.getStatusHistory().add(new PurchaseStatusChange(po.getStatus(), LocalDateTime.now(), "Restored from the Trash"));
            PurchaseOrder first = poRepository.save(po);
            if (first.getStatus() == PurchaseOrderStatus.RECEIVED) {
                reconcileStock(first, client);
                return poRepository.save(first);
            }
            return first;
        });
        activity.record(back.getClientId(), ActivityService.PURCHASES, "RESTORED", "Restored purchase " + back.getCode() + " from the Trash", back.getId());
        return back;
    }

    private static String supplierPart(PurchaseOrder po) {
        return StringUtils.isNullOrEmpty(po.getSupplierName()) ? "" : " from " + po.getSupplierName();
    }

    private static String detail(PurchaseOrder po) {
        int units = po.getLines().stream().mapToInt(l -> l.getQtyOrdered() == null ? 0 : l.getQtyOrdered()).sum();
        return (StringUtils.isNullOrEmpty(po.getSupplierName()) ? "" : po.getSupplierName() + " · ")
                + po.getLines().size() + " item" + (po.getLines().size() == 1 ? "" : "s") + " · " + units + " unit(s) · "
                + (po.getStatus() == null ? "" : po.getStatus().getLabel());
    }

    /** The purchase's fields as the activity log shows them. */
    static Map<String, String> snapshot(PurchaseOrder po) {
        String cur = po.getCurrencyType();
        String lines = po.getLines().stream()
                .map(l -> l.getItemTitle() + " × " + (l.getQtyOrdered() == null ? 0 : l.getQtyOrdered())
                        + (l.getUnitCost() == null ? "" : " @ " + ActivityService.money(l.getUnitCost(), cur))
                        + (l.getQtyReceived() == null ? "" : " (received " + l.getQtyReceived() + ")"))
                .collect(Collectors.joining("; "));
        return ActivityService.fields(cur)
                .text("Supplier", po.getSupplierName())
                .text("Supplier ref", po.getSupplierRef())
                .text("Order date", po.getOrderDate())
                .text("Expected", po.getExpectedDate())
                .text("Received", po.getReceivedDate())
                .money("Shipping", po.getShippingCost())
                .text("Items", lines)
                .text("Notes", po.getNotes())
                .map();
    }

    // ================================================================ stock

    /**
     * Makes the order's batches match its received quantities: creates, resizes or removes one batch per
     * line, spreads shipping equally over all units kept in stock (good plus damaged-but-sellable), re-prices
     * orders that already sold from a batch whose cost changed, and hands new stock to orders that were waiting for it.
     */
    private void reconcileStock(PurchaseOrder po, Client client) {
        List<PurchaseOrderLine> lines = po.getLines();
        List<BigDecimal> shares = ShippingSplitter.split(po.getShippingCost(),
                lines.stream().map(PurchaseOrderServiceImpl::stockUnits).toList());
        Map<String, Item> toFill = new LinkedHashMap<>();
        LocalDateTime now = LocalDateTime.now();

        for (int i = 0; i < lines.size(); i++) {
            PurchaseOrderLine line = lines.get(i);
            int good = stockUnits(line);
            StockBatch batch = line.getBatchId() == null ? null : batchRepository.findById(line.getBatchId()).orElse(null);

            if (good == 0) {
                if (batch != null) {
                    ensureUnsold(batch, line, "set its sellable units to 0");
                    batchRepository.delete(batch);
                }
                line.setBatchId(null);
                line.setBatchNumber(null);
                continue;
            }

            Item item = itemRepository.findById(line.getItemId())
                    .orElseThrow(() -> BusinessException.notFound("\"" + line.getItemTitle() + "\" on " + po.getCode() + " no longer exists"));
            boolean created = batch == null;
            BigDecimal oldLanded = created ? null : batch.landedUnitCost();
            int oldRemaining = created ? 0 : nz(batch.getQtyRemaining());
            int sold = 0;
            if (created) {
                batch = new StockBatch();
                batch.setClientId(po.getClientId());
                batch.setItemId(item.getId());
                batch.setBatchNumber(batchRepository.findTopByItemIdOrderByBatchNumberDesc(item.getId())
                        .map(b -> b.getBatchNumber() + 1).orElse(1));
                batch.setCreatedDate(now);
            } else {
                sold = batch.qtySold();
                if (good < sold) {
                    throw BusinessException.conflict(sold + " unit(s) of \"" + line.getItemTitle()
                            + "\" from this delivery are already sold, so its sellable units (good + damaged sellable) cannot be less than " + sold);
                }
            }
            batch.setQtyPurchased(good);
            batch.setQtyRemaining(good - sold);
            batch.setStatus(batch.getQtyRemaining() > 0 ? BatchStatus.ACTIVE : BatchStatus.DEPLETED);
            batch.setItemCost(line.getUnitCost());
            batch.setExtraCost(shares.get(i));
            batch.setCurrencyType(po.getCurrencyType());
            batch.setPurchaseDate(po.getReceivedDate()); // FIFO follows the day stock arrived
            batch.setOrderDate(po.getOrderDate());
            batch.setSupplierRef(firstNonBlank(po.getSupplierRef(), po.getCode()));
            batch.setPurchaseOrderId(po.getId());
            batch.setPurchaseOrderCode(po.getCode());
            batch.setQtyOrdered(line.getQtyOrdered());
            batch.setQtyDamagedSellable(nz(line.getQtyDamagedSellable()));
            batch.setQtyDamaged(nz(line.getQtyDamaged()));
            batch.setDamageNote(line.getDamageNote());
            batch.setUpdatedDate(now);
            StockBatch saved = batchRepository.save(batch); // @Version rejects it if a sale took stock meanwhile

            line.setBatchId(saved.getId());
            line.setBatchNumber(saved.getBatchNumber());
            if (!created && saved.landedUnitCost().compareTo(oldLanded) != 0) {
                stockLedger.repriceBatch(saved, client);
            }
            if (saved.getQtyRemaining() > oldRemaining) {
                toFill.put(item.getId(), item);
            }
        }
        toFill.values().forEach(item -> stockLedger.fillBackorders(item, client));
    }

    /** Deletes every batch of a received order, refusing if any unit from it was sold. */
    private void removeBatches(PurchaseOrder po, String action) {
        List<StockBatch> batches = new ArrayList<>();
        for (PurchaseOrderLine line : po.getLines()) {
            if (line.getBatchId() == null) {
                continue;
            }
            StockBatch batch = batchRepository.findById(line.getBatchId()).orElse(null);
            if (batch != null) {
                ensureUnsold(batch, line, action);
                batches.add(batch);
            }
            line.setBatchId(null);
            line.setBatchNumber(null);
        }
        batchRepository.deleteAll(batches);
    }

    private void ensureUnsold(StockBatch batch, PurchaseOrderLine line, String action) {
        if (batch.qtySold() > 0 || !orderRepository.findByAllocationsBatchId(batch.getId()).isEmpty()) {
            throw BusinessException.conflict(Math.max(batch.qtySold(), 1) + " unit(s) of \"" + line.getItemTitle()
                    + "\" from this delivery are already sold, so you cannot " + action
                    + ". Edit the received quantities instead.");
        }
    }

    // ================================================================ validation / mapping

    private void applyHeader(PurchaseOrder po, PurchaseOrderReqParam req, Client client) {
        po.setSupplierName(trim(req.getSupplierName(), 120));
        po.setSupplierRef(trim(req.getSupplierRef(), 100));
        po.setSupplierContact(trim(req.getSupplierContact(), 120));
        String phone = trim(req.getSupplierPhone(), 40);
        if (phone != null && !phone.matches("[0-9+()\\-.\\s/]{4,40}")) {
            throw BusinessException.badRequest("Supplier phone can only contain digits, spaces and + ( ) - .");
        }
        po.setSupplierPhone(phone);
        String email = trim(req.getSupplierEmail(), 200);
        if (email != null && !email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw BusinessException.badRequest("Supplier email doesn't look right");
        }
        po.setSupplierEmail(email);
        String link = trim(req.getSupplierLink(), 500);
        if (link != null && !link.matches("(?i)^(https?://)?[^\\s]+\\.[^\\s]+$")) {
            throw BusinessException.badRequest("Supplier link should be a web address, e.g. https://store.example.com");
        }
        po.setSupplierLink(link);
        po.setNotes(trim(req.getNotes(), 1000));
        LocalDate orderDate = req.getOrderDate() != null ? req.getOrderDate()
                : po.getOrderDate() != null ? po.getOrderDate() : LocalDate.now();
        if (orderDate.isAfter(LocalDate.now().plusDays(1))) {
            throw BusinessException.badRequest("Order date cannot be in the future");
        }
        po.setOrderDate(orderDate);
        if (req.getExpectedDate() != null && req.getExpectedDate().isBefore(orderDate)) {
            throw BusinessException.badRequest("Expected arrival cannot be before the order date");
        }
        po.setExpectedDate(req.getExpectedDate());
        String currency = StockServiceImpl.normalizeCurrency(req.getCurrencyType());
        po.setCurrencyType(firstNonBlank(currency, po.getCurrencyType(), client.getClientCurrency(), "USD"));
        po.setShippingCost(validShipping(req.getShippingCost()));
    }

    /**
     * Validates the requested lines and turns them into order lines, creating new items on the way.
     * Lines that keep their lineId keep their identity (and receipt data, which is irrelevant before receipt).
     */
    private List<PurchaseOrderLine> buildLines(PurchaseOrder po, List<PurchaseOrderReqParam.Line> reqLines, Client client,
                                               List<PurchaseOrderLine> existing, boolean withReceipt) {
        if (reqLines == null || reqLines.isEmpty()) {
            throw BusinessException.badRequest("Add at least one item to the order");
        }
        if (reqLines.size() > MAX_LINES) {
            throw BusinessException.badRequest("An order can have at most " + MAX_LINES + " items");
        }
        Set<String> existingIds = existing.stream().map(PurchaseOrderLine::getLineId).collect(Collectors.toSet());
        Set<String> seenItems = new HashSet<>();
        Set<String> seenNewNumbers = new HashSet<>();
        List<PurchaseOrderLine> lines = new ArrayList<>();

        for (int i = 0; i < reqLines.size(); i++) {
            PurchaseOrderReqParam.Line r = reqLines.get(i);
            String row = "Row " + (i + 1) + ": ";
            if (r == null) {
                throw BusinessException.badRequest(row + "is empty");
            }
            validQty(r.getQtyOrdered(), row + "ordered quantity", 1);
            if (r.getUnitCost() == null || r.getUnitCost().signum() < 0) {
                throw BusinessException.badRequest(row + "enter a unit cost of 0 or more");
            }
            if (r.getLowStockThreshold() != null) {
                validQty(r.getLowStockThreshold(), row + "low-stock alert", 0);
            }

            Item item;
            if (!StringUtils.isNullOrEmpty(r.getItemId())) {
                item = itemRepository.findById(r.getItemId())
                        .orElseThrow(() -> BusinessException.notFound(row + "item not found. It may have been deleted."));
                if (!Objects.equals(item.getClientId(), client.getId())) {
                    throw BusinessException.badRequest(row + "this item belongs to another client");
                }
                if (r.getLowStockThreshold() != null && !r.getLowStockThreshold().equals(item.getLowStockThreshold())) {
                    item.setLowStockThreshold(r.getLowStockThreshold());
                    item.setUpdatedDate(LocalDateTime.now());
                    item = itemRepository.save(item);
                }
            } else if (r.getNewItem() != null) {
                if (r.getLowStockThreshold() != null && r.getNewItem().getLowStockThreshold() == null) {
                    r.getNewItem().setLowStockThreshold(r.getLowStockThreshold());
                }
                item = createItem(r.getNewItem(), row, po, client, seenNewNumbers);
            } else {
                throw BusinessException.badRequest(row + "choose an item or add a new one");
            }
            if (!seenItems.add(item.getId())) {
                throw BusinessException.badRequest("\"" + item.getItemTitle() + "\" is in the order twice. Put all its units in one row.");
            }
            if (!StringUtils.isNullOrEmpty(item.getCurrencyType()) && !item.getCurrencyType().equalsIgnoreCase(po.getCurrencyType())) {
                throw BusinessException.badRequest(row + "\"" + item.getItemTitle() + "\" is costed in " + item.getCurrencyType()
                        + " but this order is in " + po.getCurrencyType() + ". Use one currency per order.");
            }

            PurchaseOrderLine line = new PurchaseOrderLine();
            line.setLineId(!StringUtils.isNullOrEmpty(r.getLineId()) && existingIds.contains(r.getLineId())
                    ? r.getLineId() : UUID.randomUUID().toString());
            line.setItemId(item.getId());
            line.setItemTitle(item.getItemTitle());
            line.setItemNumber(item.getItemNumber());
            line.setQtyOrdered(r.getQtyOrdered());
            line.setUnitCost(r.getUnitCost());
            if (withReceipt) {
                setReceipt(line, r.getQtyReceived() == null ? r.getQtyOrdered() : r.getQtyReceived(),
                        r.getQtyDamagedSellable() == null ? 0 : r.getQtyDamagedSellable(),
                        r.getQtyDamaged() == null ? 0 : r.getQtyDamaged(), r.getDamageNote());
            }
            lines.add(line);
        }
        return lines;
    }

    private Item createItem(PurchaseOrderReqParam.NewItem n, String row, PurchaseOrder po, Client client, Set<String> seenNumbers) {
        String title = trim(n.getItemTitle(), 300);
        String number = trim(n.getItemNumber(), 100);
        if (title == null) {
            throw BusinessException.badRequest(row + "enter the new item's title");
        }
        if (number == null) {
            throw BusinessException.badRequest(row + "enter the new item's item number");
        }
        if (!seenNumbers.add(number)) {
            throw BusinessException.badRequest(row + "item number " + number + " is used by two new items");
        }
        itemRepository.findByClientIdAndItemNumber(client.getId(), number).ifPresent(existing -> {
            throw BusinessException.conflict(row + "item number " + number + " already exists (\"" + existing.getItemTitle()
                    + "\"). Pick it from the list instead.");
        });
        if (n.getLowStockThreshold() != null && n.getLowStockThreshold() < 0) {
            throw BusinessException.badRequest(row + "low-stock alert cannot be negative");
        }
        Item item = new Item();
        item.setClientId(client.getId());
        item.setItemTitle(title);
        item.setItemNumber(number);
        item.setCurrencyType(po.getCurrencyType());
        item.setLowStockThreshold(n.getLowStockThreshold());
        item.setSupplierName(po.getSupplierName());
        item.setSupplierEmail(po.getSupplierEmail());
        item.setSupplierPhone(po.getSupplierPhone());
        item.setSupplierLink(po.getSupplierLink());
        item.setCreatedDate(LocalDateTime.now());
        item.setUpdatedDate(item.getCreatedDate());
        return itemRepository.save(item);
    }

    /** After receipt only costs and received quantities can change; the set of items stays fixed. */
    private void applyReceivedLineEdits(PurchaseOrder po, List<PurchaseOrderReqParam.Line> reqLines) {
        if (reqLines == null || reqLines.isEmpty()) {
            return; // header-only edit
        }
        Map<String, PurchaseOrderReqParam.Line> byId = new HashMap<>();
        for (PurchaseOrderReqParam.Line r : reqLines) {
            if (r == null || StringUtils.isNullOrEmpty(r.getLineId()) || byId.put(r.getLineId(), r) != null) {
                throw BusinessException.badRequest("Items cannot be added to or removed from a received order. Undo the receipt first.");
            }
        }
        Map<String, PurchaseOrderLine> current = po.getLines().stream()
                .collect(Collectors.toMap(PurchaseOrderLine::getLineId, Function.identity()));
        if (!current.keySet().equals(byId.keySet())) {
            throw BusinessException.badRequest("Items cannot be added to or removed from a received order. Undo the receipt first.");
        }
        for (PurchaseOrderLine line : po.getLines()) {
            PurchaseOrderReqParam.Line r = byId.get(line.getLineId());
            String row = "\"" + line.getItemTitle() + "\": ";
            if (r.getItemId() != null && !r.getItemId().equals(line.getItemId())) {
                throw BusinessException.badRequest(row + "the item of a received line cannot change. Undo the receipt first.");
            }
            if (r.getQtyOrdered() != null) {
                validQty(r.getQtyOrdered(), row + "ordered quantity", 1);
                line.setQtyOrdered(r.getQtyOrdered());
            }
            if (r.getUnitCost() != null) {
                if (r.getUnitCost().signum() < 0) {
                    throw BusinessException.badRequest(row + "unit cost cannot be negative");
                }
                line.setUnitCost(r.getUnitCost());
            }
            setReceipt(line,
                    r.getQtyReceived() != null ? r.getQtyReceived() : line.getQtyReceived(),
                    r.getQtyDamagedSellable() != null ? r.getQtyDamagedSellable() : nz(line.getQtyDamagedSellable()),
                    r.getQtyDamaged() != null ? r.getQtyDamaged() : nz(line.getQtyDamaged()),
                    r.getDamageNote() != null ? r.getDamageNote() : line.getDamageNote());
        }
    }

    private static void setReceipt(PurchaseOrderLine line, Integer good, Integer damagedSellable, Integer damaged, String note) {
        String row = "\"" + line.getItemTitle() + "\": ";
        validQty(good, row + "good units received", 0);
        validQty(damagedSellable, row + "damaged sellable units", 0);
        validQty(damaged, row + "written-off units", 0);
        line.setQtyReceived(good);
        line.setQtyDamagedSellable(damagedSellable);
        line.setQtyDamaged(damaged);
        line.setDamageNote(trim(note, 500));
    }

    /** Units of a line that go into stock: good plus damaged-but-sellable. */
    static int stockUnits(PurchaseOrderLine line) {
        return nz(line.getQtyReceived()) + nz(line.getQtyDamagedSellable());
    }

    private static void validQty(Integer qty, String what, int min) {
        if (qty == null || qty < min) {
            throw BusinessException.badRequest(what + (min > 0 ? " must be at least " + min : " cannot be negative"));
        }
        if (qty > MAX_QTY) {
            throw BusinessException.badRequest(what + " is too large");
        }
    }

    private static BigDecimal validShipping(BigDecimal shipping) {
        if (shipping == null) {
            return BigDecimal.ZERO;
        }
        if (shipping.signum() < 0) {
            throw BusinessException.badRequest("Shipping cannot be negative");
        }
        return shipping;
    }

    private static LocalDate validReceivedDate(LocalDate date, LocalDate orderDate) {
        LocalDate received = date == null ? LocalDate.now() : date;
        if (received.isAfter(LocalDate.now().plusDays(1))) {
            throw BusinessException.badRequest("Received date cannot be in the future");
        }
        if (orderDate != null && received.isBefore(orderDate)) {
            throw BusinessException.badRequest("Received date cannot be before the order date");
        }
        return received;
    }

    private PurchaseOrder require(String id) {
        return poRepository.findById(Objects.toString(id, ""))
                .orElseThrow(() -> BusinessException.notFound("Purchase order not found"));
    }

    private PurchaseOrderView toView(PurchaseOrder po) {
        return toViews(List.of(po)).get(0);
    }

    private List<PurchaseOrderView> toViews(Collection<PurchaseOrder> orders) {
        List<String> batchIds = orders.stream().flatMap(o -> o.getLines().stream())
                .map(PurchaseOrderLine::getBatchId).filter(Objects::nonNull).toList();
        Map<String, StockBatch> batches = batchIds.isEmpty() ? Map.of()
                : batchRepository.findAllById(batchIds).stream().collect(Collectors.toMap(StockBatch::getId, Function.identity()));
        LocalDate today = LocalDate.now();
        List<PurchaseOrderView> views = orders.stream().map(o -> PurchaseOrderView.of(o, batches, today)).toList();
        paybackService.fillPurchases(views, batches, today);
        return views;
    }

    private static String receiptMessage(PurchaseOrderView v) {
        StringBuilder sb = new StringBuilder(v.getPurchaseOrder().getCode()).append(" received. ")
                .append(v.getTotalReceived() + v.getTotalDamagedSellable()).append(" unit(s) added to stock");
        if (v.getTotalDamagedSellable() > 0) {
            sb.append(" (").append(v.getTotalDamagedSellable()).append(" damaged · sellable)");
        }
        if (v.getTotalDamaged() > 0) {
            sb.append(", ").append(v.getTotalDamaged()).append(" written off");
        }
        if (v.getTotalShort() > 0) {
            sb.append(", ").append(v.getTotalShort()).append(" missing");
        }
        sb.append('.');
        if (v.getSoldUnits() > 0) {
            sb.append(' ').append(v.getSoldUnits()).append(" unit(s) went to eBay orders that were waiting for stock.");
        }
        return sb.toString();
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return null;
        }
        String t = value.trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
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
