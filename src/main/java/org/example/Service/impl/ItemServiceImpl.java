package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.ItemService;
import org.example.Service.StockService;
import org.example.Util.StringUtils;
import org.example.bean.requests.AddBatchReqParam;
import org.example.bean.requests.AddItemReqParam;
import org.example.bean.response.BatchView;
import org.example.bean.response.ItemStockView;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.TransactionRunner;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.repository.ClientRepository;
import org.example.enums.PurchaseOrderStatus;
import org.example.repository.ItemRepository;
import org.example.repository.PurchaseOrderRepository;
import org.example.repository.SalesOrderRepository;
import org.example.repository.StockAlertRepository;
import org.example.repository.StockBatchRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ItemServiceImpl implements ItemService {

    private final ItemRepository itemRepository;
    private final ClientRepository clientRepository;
    private final StockBatchRepository batchRepository;
    private final SalesOrderRepository orderRepository;
    private final StockAlertRepository alertRepository;
    private final PurchaseOrderRepository poRepository;
    private final StockService stockService;
    private final TransactionRunner tx;
    private final org.example.Service.stock.StockPaybackService paybackService;
    private final org.example.Service.team.ActivityService activity;

    @Override
    public CommonView createItem(String zone, AddItemReqParam req) {
        Item saved = tx.run(() -> {
            Client client = clientRepository.findById(Objects.toString(req.getClientId(), ""))
                    .orElseThrow(() -> BusinessException.notFound("Client not found"));
            validate(req);
            if (itemRepository.existsByClientIdAndItemNumber(client.getId(), req.getItemNumber().trim())) {
                throw BusinessException.conflict("This client already has an item with this item number");
            }

            Item item = new Item();
            item.setClientId(client.getId());
            copyFields(req, item);
            if (StringUtils.isNullOrEmpty(item.getCurrencyType())) {
                item.setCurrencyType(client.getClientCurrency());
            }
            item.setCreatedDate(LocalDateTime.now());
            item.setUpdatedDate(item.getCreatedDate());
            Item created = itemRepository.save(item);

            // Optional first batch, so a single form can register an item together with its first stock.
            if (req.getItemQty() != null && req.getItemQty() > 0) {
                AddBatchReqParam batch = new AddBatchReqParam(created.getId(), req.getItemQty(), req.getItemCost(),
                        req.getExtraCost(), created.getCurrencyType(), req.getPurchaseDate(), null, null);
                stockService.createBatchInTransaction(created, client, batch);
            }
            return created;
        });
        activity.record(saved.getClientId(), org.example.Service.team.ActivityService.ITEMS, "ADDED", "Added item " + saved.getItemTitle()
                + " (" + saved.getItemNumber() + ")", saved.getId());
        return new CommonView(200, "Item created successfully", stockService.buildViews(List.of(saved)).get(0));
    }

    @Override
    public CommonView getItemById(String zone, String itemId) {
        Item item = itemRepository.findById(itemId).orElseThrow(() -> BusinessException.notFound("Item not found"));
        ItemStockView view = stockService.buildViews(List.of(item)).get(0);
        List<BatchView> batches = BatchView.ofItem(batchRepository.findByItemIdOrderByPurchaseDateAscBatchNumberAsc(itemId));
        view.setBatches(batches);
        paybackService.fillItem(view, batches, java.time.LocalDate.now());
        return new CommonView(200, "Item fetched successfully", view);
    }

    @Override
    public CommonView getAllItems(String zone) {
        return new CommonView(200, "Items fetched successfully", stockService.buildViews(itemRepository.findAll()));
    }

    @Override
    public CommonView updateItem(String zone, String itemId, AddItemReqParam req) {
        Item item = itemRepository.findById(itemId).orElseThrow(() -> BusinessException.notFound("Item not found"));
        validate(req);
        if (!StringUtils.isNullOrEmpty(req.getClientId()) && !req.getClientId().equals(item.getClientId())) {
            throw BusinessException.badRequest("An item cannot be moved to another client");
        }
        String newNumber = req.getItemNumber().trim();
        if (!newNumber.equals(item.getItemNumber())
                && itemRepository.existsByClientIdAndItemNumber(item.getClientId(), newNumber)) {
            throw BusinessException.conflict("This client already has an item with this item number");
        }
        String currency = item.getCurrencyType();
        java.util.Map<String, String> before = snapshot(item);
        copyFields(req, item);
        if (StringUtils.isNullOrEmpty(item.getCurrencyType())) {
            item.setCurrencyType(currency);
        }
        item.setUpdatedDate(LocalDateTime.now());
        Item updated = itemRepository.save(item);
        var changes = org.example.Service.team.ActivityService.diff(before, snapshot(updated));
        if (!changes.isEmpty()) {
            activity.record(updated.getClientId(), org.example.Service.team.ActivityService.ITEMS, "CHANGED", "Changed item " + updated.getItemTitle(),
                    changes, updated.getId());
        }
        return new CommonView(200, "Item updated successfully", stockService.buildViews(List.of(updated)).get(0));
    }

    /** The item's details as the activity log shows them. */
    static java.util.Map<String, String> snapshot(Item i) {
        return org.example.Service.team.ActivityService.fields(i.getCurrencyType())
                .text("Title", i.getItemTitle())
                .text("Item number", i.getItemNumber())
                .money("Selling price", i.getSellingPrice())
                .money("Default postage", i.getDefaultPostage())
                .text("Low stock alert at", i.getLowStockThreshold())
                .text("Supplier", i.getSupplierName())
                .text("Supplier email", i.getSupplierEmail())
                .text("Supplier phone", i.getSupplierPhone())
                .text("Supplier link", i.getSupplierLink())
                .text("Notes", i.getNotes())
                .map();
    }

    @Override
    public CommonView deleteItem(String zone, String itemId) {
        Item gone = tx.run(() -> {
            Item item = itemRepository.findById(itemId).orElseThrow(() -> BusinessException.notFound("Item not found"));
            if (orderRepository.existsByItemId(itemId)) {
                throw BusinessException.conflict("This item has orders; it cannot be deleted");
            }
            if (poRepository.existsByLinesItemIdAndStatusNot(itemId, PurchaseOrderStatus.CANCELLED)) {
                throw BusinessException.conflict("This item is on a purchase order. Remove it from the order (or cancel the order) first.");
            }
            batchRepository.deleteByItemId(itemId);
            alertRepository.deleteByItemId(itemId);
            itemRepository.delete(item);
            return item;
        });
        activity.record(gone.getClientId(), org.example.Service.team.ActivityService.ITEMS, "DELETED", "Deleted item " + gone.getItemTitle()
                + " (" + gone.getItemNumber() + ")", gone.getId());
        return new CommonView(200, "Item deleted successfully");
    }

    @Override
    public CommonView getItemsByClientId(String zone, String clientId) {
        return new CommonView(200, "Items fetched successfully", stockService.buildViews(itemRepository.findByClientId(clientId)));
    }

    private static void validate(AddItemReqParam req) {
        if (StringUtils.isNullOrEmpty(req.getItemTitle())) {
            throw BusinessException.badRequest("itemTitle is required");
        }
        if (StringUtils.isNullOrEmpty(req.getItemNumber())) {
            throw BusinessException.badRequest("itemNumber is required");
        }
        if (req.getLowStockThreshold() != null && req.getLowStockThreshold() < 0) {
            throw BusinessException.badRequest("lowStockThreshold cannot be negative");
        }
        if (req.getDefaultPostage() != null && (req.getDefaultPostage().signum() < 0
                || req.getDefaultPostage().compareTo(new java.math.BigDecimal("100000")) > 0)) {
            throw BusinessException.badRequest("Check the default postage (0 or more, and not too high)");
        }
        if (req.getSellingPrice() != null && req.getSellingPrice().signum() < 0) {
            throw BusinessException.badRequest("The selling price can't be negative");
        }
        if (req.getSellingPrice() != null && req.getSellingPrice().compareTo(new java.math.BigDecimal("10000000")) > 0) {
            throw BusinessException.badRequest("The selling price is too large. Check for an extra digit.");
        }
    }

    private static void copyFields(AddItemReqParam req, Item item) {
        item.setItemTitle(req.getItemTitle().trim());
        item.setItemNumber(req.getItemNumber().trim());
        item.setCurrencyType(StockServiceImpl.normalizeCurrency(req.getCurrencyType()));
        item.setLowStockThreshold(req.getLowStockThreshold());
        item.setSellingPrice(req.getSellingPrice() == null ? null
                : req.getSellingPrice().setScale(2, java.math.RoundingMode.HALF_UP));
        // Left out (older forms): keep the saved one.
        if (req.getDefaultPostage() != null) {
            item.setDefaultPostage(req.getDefaultPostage().setScale(2, java.math.RoundingMode.HALF_UP));
        }
        item.setSupplierName(req.getSupplierName());
        item.setSupplierEmail(req.getSupplierEmail());
        item.setSupplierPhone(req.getSupplierPhone());
        item.setSupplierLink(req.getSupplierLink());
        item.setNotes(req.getNotes());
    }
}
