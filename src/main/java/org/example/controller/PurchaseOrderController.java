package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.example.config.access.Access.Kind;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.PurchaseOrderService;
import org.example.Util.URIs;
import org.example.bean.requests.OrderIdsReqParam;
import org.example.bean.requests.PurchaseOrderReqParam;
import org.example.bean.requests.PurchaseOrderStatusReqParam;
import org.example.bean.requests.ReceivePurchaseOrderReqParam;
import org.example.common.CommonView;
import org.example.enums.PurchaseOrderStatus;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(URIs.BASE + URIs.PURCHASE_ORDER)
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access(id = Kind.PURCHASE_ORDER)
public class PurchaseOrderController {

    private final PurchaseOrderService service;

    @Operation(summary = "Create purchase order",
            description = "One supplier order with one or more items and a single shipping cost. Lines can name an existing item "
                    + "or create a new one. Starts as ORDERED (default), IN_TRANSIT, or RECEIVED for stock already in hand.")
    @Needs(Perm.PURCHASES)
    @PostMapping(value = URIs.CREATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> create(@RequestHeader String zone, @RequestBody PurchaseOrderReqParam req) {
        return new ResponseEntity<>(service.create(zone, req), HttpStatus.OK);
    }

    @Operation(summary = "Get purchase order by ID")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.GET_BY_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getById(@RequestHeader String zone, @RequestParam String id) {
        return new ResponseEntity<>(service.getById(zone, id), HttpStatus.OK);
    }

    @Operation(summary = "Purchase orders of a client", description = "Newest first; optionally only one status")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.GET_BY_CLIENT_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getByClientId(@RequestHeader String zone, @RequestParam String clientId,
                                                    @RequestParam(required = false) PurchaseOrderStatus status) {
        return new ResponseEntity<>(service.getByClientId(zone, clientId, status), HttpStatus.OK);
    }

    @Operation(summary = "Purchase orders that include an item")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.GET_BY_ITEM_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getByItemId(@RequestHeader String zone, @RequestParam String itemId) {
        return new ResponseEntity<>(service.getByItemId(zone, itemId), HttpStatus.OK);
    }

    @Operation(summary = "Update purchase order",
            description = "Before receipt everything can change. After receipt only supplier details, dates, shipping, unit costs "
                    + "and received/damaged quantities can change; stock and the profit of sold units follow.")
    @Needs(Perm.PURCHASES)
    @PutMapping(value = URIs.UPDATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> update(@RequestHeader String zone, @RequestParam String id,
                                             @RequestBody PurchaseOrderReqParam req) {
        return new ResponseEntity<>(service.update(zone, id, req), HttpStatus.OK);
    }

    @Operation(summary = "Change purchase order status", description = "ORDERED <-> IN_TRANSIT, cancel, or reopen a cancelled order")
    @Needs(Perm.PURCHASES)
    @PutMapping(value = URIs.UPDATE_STATUS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateStatus(@RequestHeader String zone, @RequestParam String id,
                                                   @RequestBody PurchaseOrderStatusReqParam req) {
        return new ResponseEntity<>(service.updateStatus(zone, id, req), HttpStatus.OK);
    }

    @Operation(summary = "Receive purchase order",
            description = "Records good and damaged units per line. Good units become sellable batches; shipping is split "
                    + "equally over them. Orders waiting for stock are filled first.")
    @Needs(Perm.PURCHASES)
    @PostMapping(value = URIs.RECEIVE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> receive(@RequestHeader String zone, @RequestParam String id,
                                              @RequestBody(required = false) ReceivePurchaseOrderReqParam req) {
        return new ResponseEntity<>(service.receive(zone, id, req), HttpStatus.OK);
    }

    @Operation(summary = "Undo receipt", description = "Removes the order's stock again. Only while nothing from it has been sold.")
    @Needs(Perm.PURCHASES)
    @PostMapping(value = URIs.UNDO_RECEIVE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> undoReceive(@RequestHeader String zone, @RequestParam String id) {
        return new ResponseEntity<>(service.undoReceive(zone, id), HttpStatus.OK);
    }

    @Operation(summary = "Delete purchase order", description = "A received order can be deleted only while nothing from it has been sold")
    @Needs(Perm.PURCHASES)
    @DeleteMapping(value = URIs.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> delete(@RequestHeader String zone, @RequestParam String id) {
        return new ResponseEntity<>(service.delete(zone, id), HttpStatus.OK);
    }

    @Operation(summary = "Delete several purchase orders (the ticked rows)",
            description = "All go to the Trash (received ones take their units out of stock), or none when units from one were sold.")
    @Needs(Perm.PURCHASES)
    @PostMapping(value = "/delete-many", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteMany(@RequestHeader String zone, @RequestParam String clientId,
                                                 @RequestBody(required = false) OrderIdsReqParam in) {
        return new ResponseEntity<>(service.deleteMany(zone, clientId,
                (in == null ? new OrderIdsReqParam(null) : in).clean("purchase")), HttpStatus.OK);
    }
}
