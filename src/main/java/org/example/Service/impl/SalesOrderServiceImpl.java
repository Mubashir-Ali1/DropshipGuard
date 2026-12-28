package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.SalesOrderService;
import org.example.Service.profit.ProfitCalculator;
import org.example.Service.team.ActivityService;
import org.example.Service.team.TrashService;
import org.example.config.access.OrderLimits;
import org.example.entity.ActivityEntry;
import org.example.entity.TrashItem;
import org.example.Service.stock.StockLedger;
import org.example.Util.StringUtils;
import org.example.Util.TrackingNumber;
import org.example.bean.requests.AddOrderReqParam;
import org.example.bean.requests.RefundOrderReqParam;
import org.example.bean.requests.UpdateOrderStatusReqParam;
import org.example.entity.OrderRefund;
import org.example.enums.RefundType;
import org.example.enums.ReturnReason;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.TransactionRunner;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.entity.OrderStatusChange;
import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.example.repository.SalesOrderRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

@Service
@RequiredArgsConstructor
public class SalesOrderServiceImpl implements SalesOrderService {

    private final SalesOrderRepository orderRepository;
    private final ItemRepository itemRepository;
    private final ClientRepository clientRepository;
    private final StockLedger stockLedger;
    private final ProfitCalculator profitCalculator;
    private final MongoTemplate mongoTemplate;
    private final TransactionRunner tx;
    private final TrashService trash;
    private final ActivityService activity;

    @Override
    public CommonView createOrder(String zone, AddOrderReqParam req) {
        SalesOrder saved = tx.run(() -> {
            if (req == null) {
                throw BusinessException.badRequest("Order details are missing");
            }
            req.setEbayOrderNumber(StringUtils.cleanOrderNumber(req.getEbayOrderNumber()));
            Client client = requireClient(req.getClientId());
            Item item = resolveItem(client.getId(), req.getItemId(), req.getItemNumber());
            validateAmounts(req);
            validateText(req);
            validateDate(req.getOrderDate());
            OrderLimits.check(null, (req.getOrderDate() != null ? req.getOrderDate() : LocalDateTime.now()).toLocalDate(), "add");
            validateCurrency(req.getCurrencyType(), item, client);
            if (StringUtils.isNullOrEmpty(req.getEbayOrderNumber()) || req.getEbayOrderNumber().isBlank()) {
                throw BusinessException.badRequest("Enter the order number");
            }
            String ebayOrderNumber = req.getEbayOrderNumber().trim();
            String variation = trim(req.getItemVariation(), 120);
            if (orderRepository.existsByClientIdAndEbayOrderNumberAndItemIdAndVariationKey(client.getId(), ebayOrderNumber, item.getId(), variationKey(variation))) {
                throw BusinessException.conflict("Order " + ebayOrderNumber + " is already recorded for \""
                        + item.getItemTitle() + "\". Edit that order instead of adding it again.");
            }
            OrderStatus status = req.getStatus() == null ? OrderStatus.PENDING : req.getStatus();
            if (status.isTerminal()) {
                throw BusinessException.badRequest("A new order can't start as " + status.getLabel().toLowerCase()
                        + ". Record it first, then cancel or refund it.");
            }

            if (StringUtils.isNullOrEmpty(req.getCurrencyType()) && !StringUtils.isNullOrEmpty(item.getCurrencyType())) {
                req.setCurrencyType(item.getCurrencyType());
            }
            SalesOrder order = new SalesOrder();
            order.setClientId(client.getId());
            order.setEbayOrderNumber(ebayOrderNumber);
            order.setItemVariation(variation);
            order.setVariationKey(variationKey(variation));
            copyEditableFields(req, order, client);
            setItem(order, item);
            order.setQuantity(req.getQuantity());
            order.setOrderDate(req.getOrderDate() != null ? req.getOrderDate() : LocalDateTime.now());
            order.setStatus(status);
            order.getStatusHistory().add(new OrderStatusChange(status, LocalDateTime.now(), "Order created"));
            order.setCreatedDate(LocalDateTime.now());
            order.setCreatedBy(org.example.config.AuthInterceptor.currentUserIdOrNull());
            order.setUpdatedDate(order.getCreatedDate());

            stockLedger.allocate(order, item, client);
            try {
                return orderRepository.save(order);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                throw BusinessException.conflict("Order " + ebayOrderNumber + " was just added (maybe by someone else). Refresh to see it.");
            }
        });
        activity.record(saved.getClientId(), ActivityService.STOCK, "ADDED",
                "Added order " + saved.getEbayOrderNumber() + " (" + saved.getItemTitle() + ")", saved.getId());
        String message = saved.getShortageQty() > 0
                ? "Order saved. Only " + saved.allocatedQty() + " of " + saved.getQuantity()
                  + " unit(s) were in stock; " + saved.getShortageQty()
                  + " unit(s) are waiting and will be filled when you receive a purchase of this item"
                : "Order saved. " + saved.getQuantity() + " unit(s) taken from stock";
        return new CommonView(200, message, saved);
    }

    @Override
    public CommonView getOrderById(String zone, String orderId) {
        return new CommonView(200, "Order fetched successfully", requireOrder(orderId));
    }

    @Override
    public CommonView getOrdersByClientId(String zone, String clientId, OrderStatus status, LocalDate from, LocalDate to) {
        requireClient(clientId);
        if (from != null && to != null && from.isAfter(to)) {
            throw BusinessException.badRequest("The start date is after the end date");
        }
        Criteria criteria = Criteria.where("clientId").is(clientId);
        if (status != null) {
            criteria.and("status").is(status);
        }
        if (from != null || to != null) {
            Criteria date = criteria.and("orderDate");
            if (from != null) {
                date.gte(from.atStartOfDay());
            }
            if (to != null) {
                date.lt(to.plusDays(1).atStartOfDay());
            }
        }
        List<SalesOrder> orders = mongoTemplate.find(
                Query.query(criteria).with(Sort.by(Sort.Direction.DESC, "orderDate")), SalesOrder.class);
        return new CommonView(200, "Orders fetched successfully", orders);
    }

    @Override
    public CommonView updateOrder(String zone, String orderId, AddOrderReqParam req) {
        AtomicReference<Map<String, String>> before = new AtomicReference<>();
        SalesOrder saved = tx.run(() -> {
            if (req == null) {
                throw BusinessException.badRequest("Order details are missing");
            }
            req.setEbayOrderNumber(StringUtils.cleanOrderNumber(req.getEbayOrderNumber()));
            SalesOrder order = requireOrder(orderId);
            OrderLimits.check(order.getCreatedBy(), dayOf(order), "change");
            before.set(snapshot(order));
            Client client = requireClient(order.getClientId());
            if (!order.isActive()) {
                // Closed orders keep their numbers; only the note can still change.
                validateText(req);
                order.setNotes(trim(req.getNotes(), 1000));
                // A cancelled order's kept loss (labels not voided, fees not credited) can still be set.
                if (order.getStatus() == OrderStatus.CANCELLED && req.getCancelledLoss() != null) {
                    order.setCancelledLoss(extra(req.getCancelledLoss(), "The cancelled order's loss"));
                }
                if (req.getTrackingNumber() != null) {
                    order.setTrackingNumber(TrackingNumber.clean(req.getTrackingNumber()));
                }
                order.setUpdatedDate(LocalDateTime.now());
                return orderRepository.save(order);
            }
            validateAmounts(req);
            validateText(req);
            validateDate(req.getOrderDate());
            OrderRefund refund = order.getRefund();
            if (refund != null) {
                if (refund.getAmount() != null && req.getSalePrice().compareTo(refund.getAmount()) <= 0) {
                    throw BusinessException.badRequest("This order has a partial refund of " + fmt(refund.getAmount(), order.getCurrencyType())
                            + ", so the sale price must stay above that. Change or remove the refund first.");
                }
                if (refund.getEbayFeeCredit() != null && nz(req.getEbayFees()).compareTo(refund.getEbayFeeCredit()) < 0) {
                    throw BusinessException.badRequest("The marketplace gave back " + fmt(refund.getEbayFeeCredit(), order.getCurrencyType())
                            + " of the fees on this order's refund, so the marketplace fees can't be lower than that.");
                }
            }

            Item newItem = (StringUtils.isNullOrEmpty(req.getItemId()) && StringUtils.isNullOrEmpty(req.getItemNumber()))
                    ? requireItem(order.getItemId())
                    : resolveItem(client.getId(), req.getItemId(), req.getItemNumber());
            validateCurrency(req.getCurrencyType(), newItem, client);
            String newOrderNumber = StringUtils.isNullOrEmpty(req.getEbayOrderNumber()) || req.getEbayOrderNumber().isBlank()
                    ? order.getEbayOrderNumber() : req.getEbayOrderNumber().trim();
            boolean itemChanged = !newItem.getId().equals(order.getItemId());
            if ((itemChanged || !newOrderNumber.equals(order.getEbayOrderNumber()))
                    && orderRepository.existsByClientIdAndEbayOrderNumberAndItemIdAndVariationKey(client.getId(), newOrderNumber, newItem.getId(),
                    order.getVariationKey() == null ? "" : order.getVariationKey())) {
                throw BusinessException.conflict("Order " + newOrderNumber + " is already recorded for \""
                        + newItem.getItemTitle() + "\"");
            }
            order.setEbayOrderNumber(newOrderNumber);
            copyEditableFields(req, order, client);
            if (req.getOrderDate() != null) {
                order.setOrderDate(req.getOrderDate());
                OrderLimits.check(order.getCreatedBy(), dayOf(order), "change");
            }

            if (itemChanged || !Objects.equals(req.getQuantity(), order.getQuantity())) {
                // Give back what the order held, then take the new quantity fresh (FIFO).
                Item oldItem = requireItem(order.getItemId());
                stockLedger.release(order);
                order.setQuantity(req.getQuantity());
                setItem(order, newItem);
                stockLedger.allocate(order, newItem, client);
                order.setUpdatedDate(LocalDateTime.now());
                SalesOrder result = orderRepository.save(order);
                stockLedger.fillBackorders(oldItem, client);
                return result;
            }
            profitCalculator.apply(order, client, stockLedger.estimatedUnitCost(order.getItemId()));
            order.setUpdatedDate(LocalDateTime.now());
            return orderRepository.save(order);
        });
        var changes = ActivityService.diff(before.get(), snapshot(saved));
        if (!changes.isEmpty()) {
            activity.record(saved.getClientId(), ActivityService.STOCK, "CHANGED", "Changed order " + saved.getEbayOrderNumber(), changes, saved.getId());
        }
        String message;
        if (!saved.isActive()) {
            message = "Note saved. A " + saved.getStatus().getLabel().toLowerCase() + " order can't change otherwise.";
        } else if (saved.getShortageQty() > 0) {
            message = "Order updated. " + saved.getShortageQty() + " unit(s) are waiting for stock";
        } else {
            message = "Order updated";
        }
        return new CommonView(200, message, saved);
    }

    @Override
    public CommonView updateOrderStatus(String zone, String orderId, UpdateOrderStatusReqParam req) {
        if (req == null || req.getStatus() == null) {
            throw BusinessException.badRequest("Choose the new status");
        }
        AtomicReference<OrderStatus> was = new AtomicReference<>();
        SalesOrder saved = tx.run(() -> {
            SalesOrder order = requireOrder(orderId);
            OrderStatus next = req.getStatus();
            if (order.getStatus() == next) {
                throw BusinessException.badRequest("The order is already " + next.getLabel().toLowerCase());
            }
            OrderLimits.check(order.getCreatedBy(), dayOf(order), "change");
            was.set(order.getStatus());
            if (!order.getStatus().canTransitionTo(next)) {
                String why = order.getStatus().isTerminal()
                        ? "it is already " + order.getStatus().getLabel().toLowerCase()
                        : next == OrderStatus.CANCELLED ? "it has already shipped. Record a refund instead"
                        : next == OrderStatus.RETURN_REQUESTED ? "a return can only start once the order has shipped"
                        : order.getStatus() == OrderStatus.RETURN_REQUESTED
                          ? "an open return ends with a refund, or by closing it (back to delivered)"
                        : "orders only move forward";
                throw BusinessException.badRequest("The order can't change from " + order.getStatus().getLabel().toLowerCase()
                        + " to " + next.getLabel().toLowerCase() + ": " + why + ".");
            }
            if (next == OrderStatus.REFUNDED) {
                if (order.getStatus().hasShipped()) {
                    throw BusinessException.badRequest("This order has already shipped. Use \"Record refund\" so the return, "
                            + "the refund amount and any return label are saved and the profit stays right.");
                }
                // Not shipped yet: a full refund, every unit is still here and goes back into stock.
                RefundOrderReqParam full = new RefundOrderReqParam();
                full.setType(RefundType.FULL);
                full.setItemReturned(false);
                full.setNote(req.getNote());
                return applyRefund(order, full);
            }
            String note = trim(req.getNote(), 500);
            if (next == OrderStatus.RETURN_REQUESTED) {
                order.setReturnReason(req.getReturnReason() == null ? ReturnReason.OTHER : req.getReturnReason());
                order.setReturnTrackingNumber(validTracking(req.getReturnTrackingNumber()));
                order.setReturnRequestedAt(LocalDateTime.now());
                if (note == null) {
                    note = "Return requested: " + order.getReturnReason().getLabel().toLowerCase();
                }
            } else if (order.getStatus() == OrderStatus.RETURN_REQUESTED && note == null) {
                note = "Return closed without a refund";
            }
            order.setStatus(next);
            order.getStatusHistory().add(new OrderStatusChange(next, LocalDateTime.now(), note));
            order.setUpdatedDate(LocalDateTime.now());

            if (next.isTerminal()) {
                stockLedger.release(order);
                SalesOrder result = orderRepository.save(order);
                // The returned units may complete other orders that were waiting for this item.
                stockLedger.fillBackorders(requireItem(order.getItemId()), requireClient(order.getClientId()));
                return result;
            }
            return orderRepository.save(order);
        });
        activity.record(saved.getClientId(), ActivityService.STOCK, "STATUS",
                "Order " + saved.getEbayOrderNumber() + " is now " + saved.getStatus().getLabel().toLowerCase(),
                List.of(new ActivityEntry.Change("Status", was.get() == null ? null : was.get().getLabel(), saved.getStatus().getLabel())), saved.getId());
        String message;
        if (saved.getStatus() == OrderStatus.REFUNDED) {
            message = refundMessage(saved, false);
        } else if (saved.getStatus() == OrderStatus.CANCELLED) {
            message = "Order cancelled. Its " + saved.getQuantity() + " unit(s) are back in stock (or no longer waiting)";
        } else if (saved.getStatus() == OrderStatus.RETURN_REQUESTED) {
            message = "Return started for order " + saved.getEbayOrderNumber()
                    + ". When the parcel arrives, use \"Record refund\" to say what came back. The marketplace expects the refund within 2 business days of receiving it.";
        } else if (req.getStatus() == OrderStatus.DELIVERED && saved.getStatusHistory().size() > 1
                && saved.getStatusHistory().get(saved.getStatusHistory().size() - 2).getStatus() == OrderStatus.RETURN_REQUESTED) {
            message = "Return closed. The order is back to delivered and the sale stands.";
        } else {
            message = "Order marked as " + saved.getStatus().getLabel().toLowerCase();
        }
        return new CommonView(200, message, saved);
    }

    // ================================================================ refunds & returns

    @Override
    public CommonView refundOrder(String zone, String orderId, RefundOrderReqParam req) {
        if (req == null) {
            throw BusinessException.badRequest("Refund details are missing");
        }
        boolean[] corrected = {false};
        SalesOrder saved = tx.run(() -> {
            SalesOrder order = requireOrder(orderId);
            OrderLimits.check(order.getCreatedBy(), dayOf(order), "change");
            if (order.getStatus() == OrderStatus.CANCELLED) {
                throw BusinessException.badRequest("This order was cancelled, so the buyer was never charged. There's nothing to refund.");
            }
            if (order.getStatus() == OrderStatus.REFUNDED) {
                corrected[0] = true;
                return correctClosedRefund(order, req);
            }
            corrected[0] = order.getRefund() != null;
            return applyRefund(order, req);
        });
        activity.record(saved.getClientId(), ActivityService.STOCK, "REFUND",
                (corrected[0] ? "Changed the refund of order " : "Recorded a refund on order ") + saved.getEbayOrderNumber(), saved.getId());
        return new CommonView(200, refundMessage(saved, corrected[0]), saved);
    }

    @Override
    public CommonView removeRefund(String zone, String orderId) {
        SalesOrder saved = tx.run(() -> {
            SalesOrder order = requireOrder(orderId);
            OrderLimits.check(order.getCreatedBy(), dayOf(order), "change");
            if (order.getRefund() == null) {
                throw BusinessException.badRequest("This order has no refund to remove.");
            }
            if (!order.isActive()) {
                throw BusinessException.badRequest("This refund closed the order and its units have already been put back or written off, "
                        + "so it can't be removed. You can still correct the amounts.");
            }
            order.setRefund(null);
            order.getStatusHistory().add(new OrderStatusChange(order.getStatus(), LocalDateTime.now(), "Partial refund removed"));
            order.setUpdatedDate(LocalDateTime.now());
            profitCalculator.apply(order, requireClient(order.getClientId()), stockLedger.estimatedUnitCost(order.getItemId()));
            return orderRepository.save(order);
        });
        activity.record(saved.getClientId(), ActivityService.STOCK, "REFUND", "Removed the refund of order " + saved.getEbayOrderNumber(), saved.getId());
        return new CommonView(200, "Refund removed. The order's profit is back to the full sale.", saved);
    }

    /** Records a new refund (or replaces a partial one) on an order that is still open. Runs inside a transaction. */
    private SalesOrder applyRefund(SalesOrder order, RefundOrderReqParam req) {
        Client client = requireClient(order.getClientId());
        OrderStatus status = order.getStatus();
        if (req.getType() == null) {
            throw BusinessException.badRequest("Choose a full or a partial refund");
        }
        BigDecimal sale = nz(order.getSalePrice());
        if (sale.signum() == 0) {
            throw BusinessException.badRequest("This order's sale price is 0, so there's no money to refund. "
                    + "If the price is wrong, edit the order first.");
        }
        BigDecimal amount = refundAmount(req, sale, order.getCurrencyType());
        boolean shipped = status.hasShipped();
        boolean returned = Boolean.TRUE.equals(req.getItemReturned());
        if (returned && !shipped) {
            throw BusinessException.badRequest("This order hasn't shipped yet, so nothing can come back. "
                    + "Record the refund without a return; its units simply stay in stock.");
        }
        BigDecimal label = money(req.getReturnShippingCost(), "The return label cost");
        if (label.signum() > 0 && !shipped) {
            throw BusinessException.badRequest("There's no return label on an order that never shipped. Leave the return label at 0.");
        }
        BigDecimal feeCredit = feeCredit(req.getEbayFeeCredit(), order);
        LocalDate refundDate = refundDate(req.getRefundDate(), order);

        int qty = order.getQuantity() == null ? 0 : order.getQuantity();
        int allocated = order.allocatedQty();
        int qtyReturned = 0;
        int qtyRestocked = 0;
        if (returned) {
            qtyReturned = req.getQtyReturned() == null ? qty : req.getQtyReturned();
            if (qtyReturned < 1) {
                throw BusinessException.badRequest("Enter how many units came back (at least 1). "
                        + "If nothing came back, switch off \"Buyer sent the item back\".");
            }
            if (qtyReturned > qty) {
                throw BusinessException.badRequest("Only " + qty + " unit(s) were sold on this order, so no more than "
                        + qty + " can come back.");
            }
            qtyRestocked = req.getQtyRestocked() == null ? Math.min(qtyReturned, allocated) : req.getQtyRestocked();
            if (qtyRestocked < 0) {
                throw BusinessException.badRequest("Units back in stock can't be negative");
            }
            if (qtyRestocked > qtyReturned) {
                throw BusinessException.badRequest("Only " + qtyReturned + " unit(s) came back, so no more than "
                        + qtyReturned + " can go back into stock.");
            }
            if (qtyRestocked > allocated) {
                throw BusinessException.badRequest("Only " + allocated + " of this order's units came from your stock (the other "
                        + (qty - allocated) + " were still waiting for stock), so at most " + allocated + " can go back into stock.");
            }
        } else if (!shipped && req.getType() == RefundType.FULL) {
            // Never left: every unit taken from stock goes straight back.
            qtyRestocked = allocated;
        }
        boolean closes = returned || req.getType() == RefundType.FULL;

        OrderRefund refund = new OrderRefund();
        refund.setType(req.getType());
        refund.setAmount(amount);
        refund.setItemReturned(returned);
        refund.setQtyReturned(qtyReturned);
        refund.setQtyRestocked(qtyRestocked);
        refund.setQtyWrittenOff(qtyReturned - qtyRestocked);
        refund.setReturnShippingCost(label);
        refund.setEbayFeeCredit(feeCredit);
        refund.setRefundDate(refundDate);
        refund.setNote(trim(req.getNote(), 500));
        refund.setRecordedAt(order.getRefund() != null && order.getRefund().getRecordedAt() != null
                ? order.getRefund().getRecordedAt() : LocalDateTime.now());
        refund.setUpdatedAt(LocalDateTime.now());
        refund.setRestocked(stockLedger.restock(order, qtyRestocked));
        order.setRefund(refund);

        if (req.getReason() != null) {
            order.setReturnReason(req.getReason());
        } else if (order.getReturnReason() == null) {
            order.setReturnReason(ReturnReason.OTHER);
        }
        if (req.getReturnTrackingNumber() != null) {
            order.setReturnTrackingNumber(validTracking(req.getReturnTrackingNumber()));
        }

        boolean hadShortage = nzInt(order.getShortageQty()) > 0;
        String what = refund.getType().getLabel() + " of " + fmt(amount, order.getCurrencyType())
                + (returned ? ", " + qtyReturned + " unit(s) returned" : "");
        if (closes) {
            stockLedger.clearShortage(order);
            order.setStatus(OrderStatus.REFUNDED);
            order.getStatusHistory().add(new OrderStatusChange(OrderStatus.REFUNDED, LocalDateTime.now(), what));
        } else if (status == OrderStatus.RETURN_REQUESTED) {
            // The buyer accepted money instead of sending the item back.
            order.setStatus(OrderStatus.DELIVERED);
            order.getStatusHistory().add(new OrderStatusChange(OrderStatus.DELIVERED, LocalDateTime.now(),
                    "Return closed: buyer keeps the item with a partial refund of " + fmt(amount, order.getCurrencyType())));
        } else {
            order.getStatusHistory().add(new OrderStatusChange(status, LocalDateTime.now(), what + " (buyer keeps the item)"));
        }
        order.setUpdatedDate(LocalDateTime.now());
        profitCalculator.apply(order, client, stockLedger.estimatedUnitCost(order.getItemId()));
        SalesOrder result = orderRepository.save(order);
        if (qtyRestocked > 0 || (closes && hadShortage)) {
            // Units back in stock may complete other orders that were waiting for this item.
            itemRepository.findById(order.getItemId()).ifPresent(item -> stockLedger.fillBackorders(item, client));
        }
        return result;
    }

    /**
     * Corrects the money on a refund that already closed the order. Units were already put back or written off,
     * so the return itself (returned / restocked quantities) can't change any more.
     */
    private SalesOrder correctClosedRefund(SalesOrder order, RefundOrderReqParam req) {
        Client client = requireClient(order.getClientId());
        OrderRefund refund = order.getRefund();
        if (refund == null) {
            throw BusinessException.badRequest("This order was refunded before refund details were tracked. Refresh the page and try again.");
        }
        if (req.getItemReturned() != null && req.getItemReturned() != refund.isItemReturned()) {
            throw BusinessException.badRequest("Whether the item came back can't be changed after the refund closed the order, "
                    + "because the stock has already been updated. You can still correct the amounts.");
        }
        if ((req.getQtyReturned() != null && req.getQtyReturned() != nzInt(refund.getQtyReturned()))
                || (req.getQtyRestocked() != null && req.getQtyRestocked() != nzInt(refund.getQtyRestocked()))) {
            throw BusinessException.badRequest("Returned and restocked units can't be changed after the refund was recorded, "
                    + "because the stock has already moved. Adjust the stock from the In stock page if a count was wrong.");
        }
        if (req.getType() == null) {
            throw BusinessException.badRequest("Choose a full or a partial refund");
        }
        if (req.getType() == RefundType.PARTIAL && !refund.isItemReturned()) {
            throw BusinessException.badRequest("A partial refund where the buyer keeps the item leaves the order open, "
                    + "but this order is already closed. It can only stay a full refund.");
        }
        boolean shipped = order.getStatusHistory().stream().anyMatch(h -> h.getStatus() != null && h.getStatus().hasShipped());
        BigDecimal label = money(req.getReturnShippingCost(), "The return label cost");
        if (label.signum() > 0 && !shipped) {
            throw BusinessException.badRequest("There's no return label on an order that never shipped. Leave the return label at 0.");
        }
        refund.setType(req.getType());
        refund.setAmount(refundAmount(req, nz(order.getSalePrice()), order.getCurrencyType()));
        refund.setReturnShippingCost(label);
        refund.setEbayFeeCredit(feeCredit(req.getEbayFeeCredit(), order));
        refund.setRefundDate(refundDate(req.getRefundDate(), order));
        refund.setNote(trim(req.getNote(), 500));
        refund.setAutoFilled(false);
        refund.setUpdatedAt(LocalDateTime.now());
        if (req.getReason() != null) {
            order.setReturnReason(req.getReason());
        }
        if (req.getReturnTrackingNumber() != null) {
            order.setReturnTrackingNumber(validTracking(req.getReturnTrackingNumber()));
        }
        order.setUpdatedDate(LocalDateTime.now());
        profitCalculator.apply(order, client, BigDecimal.ZERO);
        return orderRepository.save(order);
    }

    private static BigDecimal refundAmount(RefundOrderReqParam req, BigDecimal sale, String currency) {
        if (req.getType() == RefundType.FULL) {
            return sale;
        }
        BigDecimal amount = req.getAmount();
        if (amount == null) {
            throw BusinessException.badRequest("Enter how much you refunded");
        }
        amount = amount.setScale(2, java.math.RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            throw BusinessException.badRequest("A partial refund must be more than 0");
        }
        if (amount.compareTo(sale) > 0) {
            throw BusinessException.badRequest("You can't refund more than the buyer paid (" + fmt(sale, currency) + ").");
        }
        if (amount.compareTo(sale) == 0) {
            throw BusinessException.badRequest("That's the whole sale price (" + fmt(sale, currency) + "). Choose \"Full refund\" instead.");
        }
        return amount;
    }

    private static BigDecimal feeCredit(BigDecimal value, SalesOrder order) {
        BigDecimal credit = money(value, "The marketplace fee credit");
        BigDecimal fees = nz(order.getEbayFees());
        if (credit.compareTo(fees) > 0) {
            throw BusinessException.badRequest(fees.signum() == 0
                    ? "No marketplace fees are recorded on this order, so there's nothing for the marketplace to give back. Leave the fee credit at 0."
                    : "The marketplace can't give back more than the fees you paid on this order (" + fmt(fees, order.getCurrencyType()) + ").");
        }
        return credit;
    }

    private static LocalDate refundDate(LocalDate date, SalesOrder order) {
        LocalDate d = date == null ? LocalDate.now() : date;
        if (d.isAfter(LocalDate.now().plusDays(1))) {
            throw BusinessException.badRequest("The refund date can't be in the future");
        }
        if (order.getOrderDate() != null && d.isBefore(order.getOrderDate().toLocalDate())) {
            throw BusinessException.badRequest("The refund date is before the order date (" + order.getOrderDate().toLocalDate()
                    + "). Check the date.");
        }
        return d;
    }

    /** Null and blank become 0; negatives and huge values are rejected with a friendly message. */
    private static BigDecimal money(BigDecimal value, String what) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        if (value.signum() < 0) {
            throw BusinessException.badRequest(what + " can't be negative");
        }
        if (value.compareTo(MAX_AMOUNT) > 0) {
            throw BusinessException.badRequest(what + " is too large. Check for an extra digit.");
        }
        return value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private static String validTracking(String value) {
        String t = trim(value, 1000);
        if (t == null) {
            return null;
        }
        if (t.length() > 60) {
            throw BusinessException.badRequest("The return tracking number is too long (60 characters max)");
        }
        if (!t.matches("[A-Za-z0-9 \\-]+")) {
            throw BusinessException.badRequest("The return tracking number can only contain letters, digits, spaces and dashes");
        }
        return t.toUpperCase();
    }

    private static String refundMessage(SalesOrder o, boolean corrected) {
        OrderRefund r = o.getRefund();
        if (r == null) {
            return "Order refunded";
        }
        String cur = o.getCurrencyType();
        StringBuilder sb = new StringBuilder(corrected ? "Refund updated. " : "");
        sb.append(r.getType() == RefundType.FULL ? "Full refund of " : "Partial refund of ").append(fmt(r.getAmount(), cur)).append(" recorded");
        if (r.isItemReturned()) {
            sb.append(". ").append(r.getQtyReturned()).append(" unit(s) returned");
            if (r.restockedQty() > 0) {
                sb.append(", ").append(r.restockedQty()).append(" back in stock");
            }
            if (nzInt(r.getQtyWrittenOff()) > 0) {
                sb.append(", ").append(r.getQtyWrittenOff()).append(" written off");
            }
        } else if (o.getStatus() == OrderStatus.REFUNDED && r.restockedQty() > 0) {
            sb.append(". It never shipped, so its ").append(r.restockedQty()).append(" unit(s) are back in stock");
        } else if (o.getStatus() == OrderStatus.REFUNDED) {
            sb.append(". Nothing came back, so the units count as lost");
        } else {
            sb.append(". The buyer keeps the item and the order stays open");
        }
        if (o.getNetProfit() != null) {
            sb.append(". Profit on this order is now ").append(fmt(o.getNetProfit(), cur));
        }
        return sb.append('.').toString();
    }

    private static String fmt(BigDecimal v, String currency) {
        BigDecimal n = v == null ? BigDecimal.ZERO : v.setScale(2, java.math.RoundingMode.HALF_UP);
        return (StringUtils.isNullOrEmpty(currency) ? "" : currency + " ") + n.toPlainString();
    }

    private static int nzInt(Integer v) {
        return v == null ? 0 : v;
    }

    @Override
    public CommonView deleteOrder(String zone, String orderId) {
        SalesOrder gone = tx.run(() -> {
            SalesOrder order = requireOrder(orderId);
            OrderLimits.check(order.getCreatedBy(), dayOf(order), "delete");
            trash.put(TrashItem.STOCK_ORDER, order.getClientId(), "Order " + order.getEbayOrderNumber(), detail(order), order);
            boolean wasActive = order.isActive();
            if (wasActive) {
                stockLedger.release(order);
            }
            orderRepository.delete(order);
            if (wasActive) {
                itemRepository.findById(order.getItemId()).ifPresent(item ->
                        stockLedger.fillBackorders(item, clientRepository.findById(order.getClientId()).orElse(null)));
            }
            return order;
        });
        activity.record(gone.getClientId(), ActivityService.STOCK, "DELETED", "Deleted order " + gone.getEbayOrderNumber() + " (moved to Trash)", gone.getId());
        return new CommonView(200, "Order moved to the Trash (kept 30 days). Any stock it held is back in stock");
    }

    @Override
    public CommonView deleteOrders(String zone, String clientId, List<String> orderIds) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Pick a client first.");
        }
        Client client = clientRepository.findById(clientId.trim())
                .orElseThrow(() -> BusinessException.notFound("This client doesn't exist any more. Pick another client."));
        List<SalesOrder> gone = tx.run(() -> {
            // Only this client's orders; ones already deleted elsewhere are skipped.
            List<SalesOrder> found = new ArrayList<>();
            orderRepository.findAllById(orderIds).forEach(o -> {
                if (client.getId().equals(o.getClientId())) {
                    found.add(o);
                }
            });
            for (SalesOrder o : found) {
                try {
                    OrderLimits.check(o.getCreatedBy(), dayOf(o), "delete");
                } catch (BusinessException e) {
                    throw new BusinessException(e.getCode(), "Order " + o.getEbayOrderNumber() + ": " + e.getMessage() + " Nothing was deleted.");
                }
            }
            java.util.Set<String> released = new java.util.LinkedHashSet<>();
            for (SalesOrder o : found) {
                trash.put(TrashItem.STOCK_ORDER, o.getClientId(), "Order " + o.getEbayOrderNumber(), detail(o), o);
                if (o.isActive()) {
                    stockLedger.release(o);
                    released.add(o.getItemId());
                }
                orderRepository.delete(o);
            }
            // The stock that came back goes to orders still waiting for it, once all the ticked ones are gone.
            for (String itemId : released) {
                itemRepository.findById(itemId).ifPresent(item -> stockLedger.fillBackorders(item, client));
            }
            return found;
        });
        for (SalesOrder o : gone) {
            activity.record(o.getClientId(), ActivityService.STOCK, "DELETED", "Deleted order " + o.getEbayOrderNumber() + " (moved to Trash)", o.getId());
        }
        int n = gone.size();
        return new CommonView(200, n + " order" + (n == 1 ? "" : "s") + " moved to the Trash (kept 30 days). Any stock they held is back in stock",
                java.util.Map.of("ordersDeleted", n));
    }

    @Override
    public SalesOrder restoreFromTrash(SalesOrder o) {
        SalesOrder back = tx.run(() -> {
            Client client = o.getClientId() == null ? null : clientRepository.findById(o.getClientId()).orElse(null);
            if (client == null) {
                throw BusinessException.conflict("Its client was deleted, so it can't come back.");
            }
            Item item = o.getItemId() == null ? null : itemRepository.findById(o.getItemId()).orElse(null);
            if (item == null) {
                throw BusinessException.conflict("The item of order " + o.getEbayOrderNumber() + " (" + o.getItemTitle()
                        + ") was deleted, so the order can't come back. Add it again.");
            }
            if (o.getId() != null && orderRepository.existsById(o.getId())) {
                throw BusinessException.conflict("Order " + o.getEbayOrderNumber() + " is already back in the orders.");
            }
            if (o.getVariationKey() == null) {
                o.setVariationKey(variationKey(o.getItemVariation()));
            }
            if (orderRepository.existsByClientIdAndEbayOrderNumberAndItemIdAndVariationKey(client.getId(), o.getEbayOrderNumber(), item.getId(), o.getVariationKey())) {
                throw BusinessException.conflict("Order " + o.getEbayOrderNumber() + " was added again after it was deleted. "
                        + "Delete the new one first if you want this one back.");
            }
            o.setVersion(null);
            o.setUpdatedDate(LocalDateTime.now());
            if (o.isActive()) {
                // Its stock went back when it was deleted: take it again (oldest batches first).
                o.setAllocations(new java.util.ArrayList<>());
                stockLedger.allocate(o, item, client);
            }
            o.getStatusHistory().add(new OrderStatusChange(o.getStatus(), LocalDateTime.now(), "Restored from the Trash"));
            return orderRepository.save(o);
        });
        activity.record(back.getClientId(), ActivityService.STOCK, "RESTORED", "Restored order " + back.getEbayOrderNumber() + " from the Trash", back.getId());
        return back;
    }

    private static java.time.LocalDate dayOf(SalesOrder o) {
        return o.getOrderDate() == null ? null : o.getOrderDate().toLocalDate();
    }

    /** The order's fields as the activity log shows them. */
    static Map<String, String> snapshot(SalesOrder o) {
        return ActivityService.fields(o.getCurrencyType())
                .text("Date", dayOf(o))
                .text("Order number", o.getEbayOrderNumber())
                .text("Item", o.getItemTitle())
                .text("Quantity", o.getQuantity())
                .money("Sale price", o.getSalePrice())
                .money("Marketplace fees", o.getEbayFees())
                .money("Shipping cost", o.getShippingCost())
                .money("Other charges", o.getOtherCharges())
                .money("Ad fees", o.getAdFees())
                .money("VAT", o.getVat())
                .money("Cancelled loss", o.getCancelledLoss())
                .text("Buyer", o.getBuyerName())
                .text("Tracking", o.getTrackingNumber())
                .text("Status", o.getStatus() == null ? null : o.getStatus().getLabel())
                .text("Notes", o.getNotes())
                .map();
    }

    private static String detail(SalesOrder o) {
        return (dayOf(o) == null ? "" : dayOf(o) + " · ") + o.getItemTitle() + " · " + nzInt(o.getQuantity()) + " unit(s) · sold for "
                + ActivityService.money(nz(o.getSalePrice()), o.getCurrencyType());
    }

    @Override
    public CommonView getOrderStatuses() {
        List<Map<String, Object>> statuses = Arrays.stream(OrderStatus.values())
                .map(s -> Map.<String, Object>of("name", s.name(), "label", s.getLabel(), "terminal", s.isTerminal(),
                        "next", Arrays.stream(OrderStatus.values()).filter(s::canTransitionTo).map(Enum::name).toList()))
                .toList();
        return new CommonView(200, "Order statuses fetched successfully", statuses);
    }

    // ---------------------------------------------------------------- helpers

    private void copyEditableFields(AddOrderReqParam req, SalesOrder order, Client client) {
        order.setBuyerName(trim(req.getBuyerName(), 120));
        // Left out (older pages): keep the saved one. A new order starts with none.
        if (req.getTrackingNumber() != null || order.getTrackingNumber() == null) {
            order.setTrackingNumber(TrackingNumber.clean(req.getTrackingNumber()));
        }
        order.setSalePrice(req.getSalePrice());
        order.setEbayFees(nz(req.getEbayFees()));
        order.setShippingCost(nz(req.getShippingCost()));
        order.setOtherCharges(nz(req.getOtherCharges()));
        // Left out (older pages): keep the saved figure; a new order starts at 0.
        if (req.getAdFees() != null || order.getId() == null) {
            order.setAdFees(extra(req.getAdFees(), "Ad fees"));
        }
        if (req.getVat() != null || order.getId() == null) {
            order.setVat(extra(req.getVat(), "VAT"));
        }
        if (req.getCancelledLoss() != null || order.getId() == null) {
            order.setCancelledLoss(extra(req.getCancelledLoss(), "The cancelled order's loss"));
        }
        order.setCurrencyType(StringUtils.isNullOrEmpty(req.getCurrencyType())
                ? (order.getCurrencyType() != null ? order.getCurrencyType() : client.getClientCurrency())
                : req.getCurrencyType().trim().toUpperCase());
        order.setNotes(trim(req.getNotes(), 1000));
    }

    /** An optional extra amount: 0 when left out, never negative or absurd. */
    private static BigDecimal extra(BigDecimal v, String label) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v.signum() < 0) {
            throw BusinessException.badRequest(label + " can't be negative");
        }
        if (v.compareTo(MAX_AMOUNT) > 0) {
            throw BusinessException.badRequest("An amount is too large. Check for an extra digit.");
        }
        return v;
    }

    /** "" when there is no variation, else the variation lower case with single spaces. */
    public static String variationKey(String variation) {
        return variation == null ? "" : variation.trim().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
    }

    private static final int MAX_QTY = 1_000_000;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("10000000");

    private static void validateText(AddOrderReqParam req) {
        if (req.getEbayOrderNumber() != null && req.getEbayOrderNumber().trim().length() > 60) {
            throw BusinessException.badRequest("The order number is too long (60 characters max)");
        }
        if (req.getBuyerName() != null && req.getBuyerName().trim().length() > 120) {
            throw BusinessException.badRequest("The buyer name is too long (120 characters max)");
        }
        if (req.getNotes() != null && req.getNotes().trim().length() > 1000) {
            throw BusinessException.badRequest("Notes are too long (1000 characters max)");
        }
    }

    /** Orders are recorded after they happen; a date far ahead is almost always a typo. */
    private static void validateDate(LocalDateTime orderDate) {
        if (orderDate != null && orderDate.toLocalDate().isAfter(LocalDate.now().plusDays(1))) {
            throw BusinessException.badRequest("The order date can't be in the future");
        }
        if (orderDate != null && orderDate.toLocalDate().isBefore(LocalDate.of(2000, 1, 1))) {
            throw BusinessException.badRequest("The order date looks wrong. Check the year.");
        }
    }

    /** Profit compares the sale with the item's cost, so both must be in the same currency. */
    private static void validateCurrency(String currency, Item item, Client client) {
        if (StringUtils.isNullOrEmpty(currency)) {
            return;
        }
        String itemCurrency = !StringUtils.isNullOrEmpty(item.getCurrencyType()) ? item.getCurrencyType() : client.getClientCurrency();
        if (!StringUtils.isNullOrEmpty(itemCurrency) && !itemCurrency.equalsIgnoreCase(currency.trim())) {
            throw BusinessException.badRequest("\"" + item.getItemTitle() + "\" is costed in " + itemCurrency
                    + ", so record its sale in " + itemCurrency + " too. Otherwise the profit would be wrong.");
        }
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

    private static void setItem(SalesOrder order, Item item) {
        order.setItemId(item.getId());
        order.setItemNumber(item.getItemNumber());
        order.setItemTitle(item.getItemTitle());
    }

    private static void validateAmounts(AddOrderReqParam req) {
        if (req.getQuantity() == null || req.getQuantity() <= 0) {
            throw BusinessException.badRequest("Enter how many units were sold (at least 1)");
        }
        if (req.getQuantity() > MAX_QTY) {
            throw BusinessException.badRequest("The quantity is too large");
        }
        if (req.getSalePrice() == null) {
            throw BusinessException.badRequest("Enter what the buyer paid");
        }
        if (req.getSalePrice().signum() < 0) {
            throw BusinessException.badRequest("The sale price can't be negative");
        }
        if (req.getEbayFees() != null && req.getEbayFees().signum() < 0) {
            throw BusinessException.badRequest("Marketplace fees can't be negative");
        }
        if (req.getShippingCost() != null && req.getShippingCost().signum() < 0) {
            throw BusinessException.badRequest("Shipping cost can't be negative");
        }
        if (req.getOtherCharges() != null && req.getOtherCharges().signum() < 0) {
            throw BusinessException.badRequest("Other charges can't be negative");
        }
        for (BigDecimal v : new BigDecimal[]{req.getSalePrice(), req.getEbayFees(), req.getShippingCost(), req.getOtherCharges()}) {
            if (v != null && v.compareTo(MAX_AMOUNT) > 0) {
                throw BusinessException.badRequest("An amount is too large. Check for an extra digit.");
            }
        }
    }

    private Item resolveItem(String clientId, String itemId, String itemNumber) {
        Item item;
        if (!StringUtils.isNullOrEmpty(itemId)) {
            item = requireItem(itemId);
        } else if (!StringUtils.isNullOrEmpty(itemNumber)) {
            item = itemRepository.findByClientIdAndItemNumber(clientId, itemNumber.trim())
                    .orElseThrow(() -> BusinessException.notFound("No item with number " + itemNumber.trim() + " for this client"));
        } else {
            throw BusinessException.badRequest("Choose the item that was sold");
        }
        if (!clientId.equals(item.getClientId())) {
            throw BusinessException.badRequest("This item belongs to another client");
        }
        return item;
    }

    private Client requireClient(String clientId) {
        if (StringUtils.isNullOrEmpty(clientId)) {
            throw BusinessException.badRequest("Choose a client first");
        }
        return clientRepository.findById(clientId)
                .orElseThrow(() -> BusinessException.notFound("Client not found. It may have been deleted."));
    }

    private Item requireItem(String itemId) {
        return itemRepository.findById(Objects.toString(itemId, ""))
                .orElseThrow(() -> BusinessException.notFound("Item not found. It may have been deleted."));
    }

    private SalesOrder requireOrder(String orderId) {
        return orderRepository.findById(Objects.toString(orderId, ""))
                .orElseThrow(() -> BusinessException.notFound("Order not found. It may have been deleted. Refresh the list."));
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
