package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.SalesOrderService;
import org.example.Util.URIs;
import org.example.bean.requests.AddOrderReqParam;
import org.example.bean.requests.OrderIdsReqParam;
import org.example.bean.requests.UpdateOrderStatusReqParam;
import org.example.common.CommonView;
import org.example.enums.OrderStatus;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping(URIs.BASE + URIs.ORDER)
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access
public class OrderController {

    private final SalesOrderService orderService;
    private final org.example.Service.OrdersDashboardService ordersDashboardService;

    @Operation(summary = "Create order", description = "Record an order and take its units from the item's batches (oldest first). "
            + "If stock is short the order is still accepted and flagged; a new batch fills it automatically.")
    @Needs(Perm.STOCK_ADD)
    @PostMapping(value = URIs.CREATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> createOrder(@RequestHeader String zone, @RequestBody AddOrderReqParam req) {
        return new ResponseEntity<>(orderService.createOrder(zone, req), HttpStatus.OK);
    }

    @Operation(summary = "Get order by ID")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.GET_BY_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getOrderById(@RequestHeader String zone, @RequestParam String orderId) {
        return new ResponseEntity<>(orderService.getOrderById(zone, orderId), HttpStatus.OK);
    }

    @Operation(summary = "Get orders of a client", description = "Newest first. Optional filters: status, from/to order date (yyyy-MM-dd, inclusive)")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.GET_BY_CLIENT_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getOrdersByClientId(
            @RequestHeader String zone,
            @RequestParam String clientId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return new ResponseEntity<>(orderService.getOrdersByClientId(zone, clientId, status, from, to), HttpStatus.OK);
    }

    @Operation(summary = "Update order", description = "Changing quantity or item returns the old units and takes new ones (FIFO). "
            + "Cancelled/refunded orders only accept a notes change.")
    @Needs(Perm.STOCK_EDIT)
    @PutMapping(value = URIs.UPDATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateOrder(@RequestHeader String zone, @RequestParam String orderId,
                                                  @RequestBody AddOrderReqParam req) {
        return new ResponseEntity<>(orderService.updateOrder(zone, orderId, req), HttpStatus.OK);
    }

    @Operation(summary = "Change order status", description = "PENDING -> ORDERED_FROM_SUPPLIER -> SHIPPED -> DELIVERED. "
            + "CANCELLED (before shipping) and REFUNDED return the stock to its batches.")
    @Needs(Perm.STOCK_EDIT)
    @PutMapping(value = URIs.UPDATE_STATUS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateOrderStatus(@RequestHeader String zone, @RequestParam String orderId,
                                                        @RequestBody UpdateOrderStatusReqParam req) {
        return new ResponseEntity<>(orderService.updateOrderStatus(zone, orderId, req), HttpStatus.OK);
    }

    @Operation(summary = "Record or correct a refund", description = "FULL refunds the whole sale price; PARTIAL a part of it. "
            + "When the buyer sent the item back, say how many units came back and how many can be sold again (those go back "
            + "into stock). A refund with a return, or any full refund, closes the order as REFUNDED. A partial refund where "
            + "the buyer keeps the item leaves the order open. Profit includes the refund, the return label and any marketplace fee credit. "
            + "On an already refunded order only the amounts, reason, tracking number, date and note can be corrected.")
    @Needs(Perm.STOCK_REFUNDS)
    @PutMapping(value = URIs.REFUND, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> refundOrder(@RequestHeader String zone, @RequestParam String orderId,
                                                  @RequestBody org.example.bean.requests.RefundOrderReqParam req) {
        return new ResponseEntity<>(orderService.refundOrder(zone, orderId, req), HttpStatus.OK);
    }

    @Operation(summary = "Remove a partial refund", description = "Only while the order is still open (the buyer kept the item)")
    @Needs(Perm.STOCK_REFUNDS)
    @DeleteMapping(value = URIs.REFUND, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> removeRefund(@RequestHeader String zone, @RequestParam String orderId) {
        return new ResponseEntity<>(orderService.removeRefund(zone, orderId), HttpStatus.OK);
    }

    @Operation(summary = "Stock orders dashboard", description = "KPIs (with the previous period of the same length), earnings & "
            + "profit over time, where the money goes, top and loss-making items, orders to ship and what needs attention. "
            + "Default period: last 15 days; at most one year. Money is in the client's currency.")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = "/dashboard", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> dashboard(
            @RequestHeader String zone,
            @RequestParam String clientId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return new ResponseEntity<>(ordersDashboardService.getDashboard(zone, clientId, from, to), HttpStatus.OK);
    }

    @Operation(summary = "All clients' stock orders", description = "One row per client: orders, earning, profit vs the previous period, "
            + "return rate, orders to ship, open returns, goal progress and the most urgent alert. Totals per currency.")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = "/overview", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> overview(
            @RequestHeader String zone,
            @RequestParam String userId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            jakarta.servlet.http.HttpServletRequest http) {
        // A team member sees their VA's clients, only the ones they were given.
        org.example.Service.auth.AuthService.AuthUser me = org.example.config.AuthInterceptor.current(http);
        return new ResponseEntity<>(ordersDashboardService.getOverview(zone, me.member() ? me.vaId() : userId, from, to, me.clientIds()), HttpStatus.OK);
    }

    @Operation(summary = "Monthly goal", description = "The client's monthly profit / orders goal (data is null when none is set)")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = "/goal", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getGoal(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(ordersDashboardService.getGoal(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Set monthly goal", description = "Give monthlyProfitTarget, monthlyOrdersTarget, or both")
    @Needs(Perm.CLIENT_SETTINGS)
    @PutMapping(value = "/goal", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> saveGoal(@RequestHeader String zone, @RequestParam String clientId,
                                               @RequestBody org.example.bean.requests.OrderGoalReqParam req) {
        return new ResponseEntity<>(ordersDashboardService.saveGoal(zone, clientId, req), HttpStatus.OK);
    }

    @Operation(summary = "Remove monthly goal")
    @Needs(Perm.CLIENT_SETTINGS)
    @DeleteMapping(value = "/goal", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteGoal(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(ordersDashboardService.deleteGoal(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Delete several orders (the ticked rows)", description = "All go to the Trash with their stock returned, or none when one is locked for the caller's role.")
    @Needs(Perm.STOCK_DELETE)
    @PostMapping(value = "/delete-many", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteOrders(@RequestHeader String zone, @RequestParam String clientId,
                                                   @RequestBody(required = false) OrderIdsReqParam in) {
        return new ResponseEntity<>(orderService.deleteOrders(zone, clientId, (in == null ? new OrderIdsReqParam(null) : in).clean()), HttpStatus.OK);
    }

    @Operation(summary = "Delete order", description = "An open order's stock is returned to its batches")
    @Needs(Perm.STOCK_DELETE)
    @DeleteMapping(value = URIs.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteOrder(@RequestHeader String zone, @RequestParam String orderId) {
        return new ResponseEntity<>(orderService.deleteOrder(zone, orderId), HttpStatus.OK);
    }

    @Operation(summary = "Order statuses", description = "All statuses with the statuses each one can move to")
    @Needs(Perm.ANYONE)
    @GetMapping(value = URIs.STATUSES, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getOrderStatuses() {
        return new ResponseEntity<>(orderService.getOrderStatuses(), HttpStatus.OK);
    }
}
