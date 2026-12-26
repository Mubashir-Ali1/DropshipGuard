package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.example.config.access.Access.Kind;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.dropship.DropshipProfitFiller;
import org.example.Service.dropship.DropshipDataService.OrderInput;
import org.example.Service.dropship.DropshipDataService.ProductInput;
import org.example.Service.dropship.DropshipDataService.RefundInput;
import org.example.Util.URIs;
import org.example.bean.requests.OrderIdsReqParam;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.entity.DropshipReading;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/**
 * A client's dropshipping orders, products and supplier readings. clientId is always a request parameter so
 * {@link AuthInterceptor} checks the client belongs to the caller; the service checks each record belongs to the client.
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(value = URIs.BASE + "/dropship", produces = MediaType.APPLICATION_JSON_VALUE)
@Access
public class DropshipDataController {

    private final DropshipDataService service;
    private final DropshipProfitFiller profits;

    public DropshipDataController(DropshipDataService service, DropshipProfitFiller profits) {
        this.service = service;
        this.profits = profits;
    }

    private static String user(HttpServletRequest request) {
        return AuthInterceptor.current(request).id();
    }

    public record StatusRequest(String status) {
    }

    @Operation(summary = "A client's dropshipping orders (newest first), products and last AliExpress readings")
    @Needs(Perm.DROP_VIEW)
    @GetMapping("/data")
    public CommonView get(@RequestParam(required = false) String clientId) {
        return new CommonView(200, "Dropshipping data", profits.filled(service.get(clientId)));
    }

    // ---------------------------------------------------------------- orders

    @Operation(summary = "Add an order (with newProduct to save a new product at the same time)")
    @Needs(Perm.DROP_ADD)
    @PostMapping(value = "/orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView createOrder(@RequestParam(required = false) String clientId, @RequestBody(required = false) OrderInput in,
                                  HttpServletRequest request) {
        return new CommonView(200, "Order added", profits.filled(service.createOrder(clientId, in, user(request))));
    }

    @Operation(summary = "Change an order (send the revision it was loaded with)")
    @Access(id = Kind.DROPSHIP_ORDER)
    @Needs(Perm.DROP_EDIT)
    @PutMapping(value = "/orders/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView updateOrder(@RequestParam(required = false) String clientId, @PathVariable String id,
                                  @RequestBody(required = false) OrderInput in, HttpServletRequest request) {
        return new CommonView(200, "Order saved", profits.filled(service.updateOrder(clientId, id, in, user(request))));
    }

    @Operation(summary = "Change only the status of an order")
    @Access(id = Kind.DROPSHIP_ORDER)
    @Needs(Perm.DROP_EDIT)
    @PatchMapping(value = "/orders/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView setStatus(@RequestParam(required = false) String clientId, @PathVariable String id,
                                @RequestBody(required = false) StatusRequest in, HttpServletRequest request) {
        return new CommonView(200, "Status changed", profits.filled(service.setStatus(clientId, id, in == null ? null : in.status(), user(request))));
    }

    @Operation(summary = "Record or change the refund to the buyer and / or the claim against the supplier of an order")
    @Access(id = Kind.DROPSHIP_ORDER)
    @Needs(Perm.DROP_REFUNDS)
    @PutMapping(value = "/orders/{id}/refund", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView saveRefund(@RequestParam(required = false) String clientId, @PathVariable String id,
                                 @RequestBody(required = false) RefundInput in, HttpServletRequest request) {
        return new CommonView(200, "Refund saved", profits.filled(service.saveRefund(clientId, id, in, user(request))));
    }

    @Operation(summary = "Remove the refund and supplier claim of an order (a fully refunded order gets its old status back)")
    @Access(id = Kind.DROPSHIP_ORDER)
    @Needs(Perm.DROP_REFUNDS)
    @DeleteMapping("/orders/{id}/refund")
    public CommonView removeRefund(@RequestParam(required = false) String clientId, @PathVariable String id, HttpServletRequest request) {
        return new CommonView(200, "Refund removed", profits.filled(service.removeRefund(clientId, id, user(request))));
    }

    @Operation(summary = "Delete an order")
    @Access(id = Kind.DROPSHIP_ORDER)
    @Needs(Perm.DROP_DELETE)
    @DeleteMapping("/orders/{id}")
    public CommonView deleteOrder(@RequestParam(required = false) String clientId, @PathVariable String id) {
        return new CommonView(200, "Order moved to the Trash (kept 30 days)", service.deleteOrder(clientId, id));
    }

    @Operation(summary = "Delete several orders (the ticked rows)", description = "All of them go to the Trash, or none when one is locked for the caller's role.")
    @Needs(Perm.DROP_DELETE)
    @PostMapping(value = "/orders/delete-many", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView deleteOrders(@RequestParam(required = false) String clientId, @RequestBody(required = false) OrderIdsReqParam in) {
        DropshipDataService.Deleted d = service.deleteOrders(clientId, (in == null ? new OrderIdsReqParam(null) : in).clean());
        int n = d.ordersDeleted();
        return new CommonView(200, n + " order" + (n == 1 ? "" : "s") + " moved to the Trash (kept 30 days)", d);
    }

    // ---------------------------------------------------------------- products

    @Operation(summary = "Save a new product")
    @Needs(Perm.DROP_PRODUCTS)
    @PostMapping(value = "/products", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView createProduct(@RequestParam(required = false) String clientId, @RequestBody(required = false) ProductInput in,
                                    HttpServletRequest request) {
        return new CommonView(200, "Product saved", service.createProduct(clientId, in, user(request)));
    }

    @Operation(summary = "Change a product (its orders get the new name, item number and link)")
    @Access(id = Kind.DROPSHIP_PRODUCT)
    @Needs(Perm.DROP_PRODUCTS)
    @PutMapping(value = "/products/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView updateProduct(@RequestParam(required = false) String clientId, @PathVariable String id,
                                    @RequestBody(required = false) ProductInput in, HttpServletRequest request) {
        return new CommonView(200, "Product saved", service.updateProduct(clientId, id, in, user(request)));
    }

    @Operation(summary = "Delete a product and all its orders")
    @Access(id = Kind.DROPSHIP_PRODUCT)
    @Needs(Perm.DROP_PRODUCTS)
    @DeleteMapping("/products/{id}")
    public CommonView deleteProduct(@RequestParam(required = false) String clientId, @PathVariable String id) {
        return new CommonView(200, "Product and its orders moved to the Trash (kept 30 days)", service.deleteProduct(clientId, id));
    }

    // ---------------------------------------------------------------- readings

    @Operation(summary = "Save the last AliExpress price / stock reading of a product")
    @Needs({Perm.DROP_ADD, Perm.DROP_EDIT, Perm.DROP_PRODUCTS})
    @PutMapping(value = "/readings/{productId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView saveReading(@RequestParam(required = false) String clientId, @PathVariable String productId,
                                  @RequestBody(required = false) DropshipReading in, HttpServletRequest request) {
        return new CommonView(200, "Reading saved", service.saveReading(clientId, productId, in, user(request)));
    }

}
