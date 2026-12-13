package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.dropship.DropshipDataService.OrderInput;
import org.example.Service.dropship.DropshipDataService.ProductInput;
import org.example.Service.dropship.DropshipDataService.RefundInput;
import org.example.Util.URIs;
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
public class DropshipDataController {

    private final DropshipDataService service;

    public DropshipDataController(DropshipDataService service) {
        this.service = service;
    }

    private static String user(HttpServletRequest request) {
        return AuthInterceptor.current(request).id();
    }

    public record StatusRequest(String status) {
    }

    @Operation(summary = "A client's dropshipping orders (newest first), products and last AliExpress readings")
    @GetMapping("/data")
    public CommonView get(@RequestParam(required = false) String clientId) {
        return new CommonView(200, "Dropshipping data", service.get(clientId));
    }

    // ---------------------------------------------------------------- orders

    @Operation(summary = "Add an order (with newProduct to save a new product at the same time)")
    @PostMapping(value = "/orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView createOrder(@RequestParam(required = false) String clientId, @RequestBody(required = false) OrderInput in,
                                  HttpServletRequest request) {
        return new CommonView(200, "Order added", service.createOrder(clientId, in, user(request)));
    }

    @Operation(summary = "Change an order (send the revision it was loaded with)")
    @PutMapping(value = "/orders/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView updateOrder(@RequestParam(required = false) String clientId, @PathVariable String id,
                                  @RequestBody(required = false) OrderInput in, HttpServletRequest request) {
        return new CommonView(200, "Order saved", service.updateOrder(clientId, id, in, user(request)));
    }

    @Operation(summary = "Change only the status of an order")
    @PatchMapping(value = "/orders/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView setStatus(@RequestParam(required = false) String clientId, @PathVariable String id,
                                @RequestBody(required = false) StatusRequest in, HttpServletRequest request) {
        return new CommonView(200, "Status changed", service.setStatus(clientId, id, in == null ? null : in.status(), user(request)));
    }

    @Operation(summary = "Record or change the refund to the buyer and / or the claim against the supplier of an order")
    @PutMapping(value = "/orders/{id}/refund", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView saveRefund(@RequestParam(required = false) String clientId, @PathVariable String id,
                                 @RequestBody(required = false) RefundInput in, HttpServletRequest request) {
        return new CommonView(200, "Refund saved", service.saveRefund(clientId, id, in, user(request)));
    }

    @Operation(summary = "Remove the refund and supplier claim of an order (a fully refunded order gets its old status back)")
    @DeleteMapping("/orders/{id}/refund")
    public CommonView removeRefund(@RequestParam(required = false) String clientId, @PathVariable String id, HttpServletRequest request) {
        return new CommonView(200, "Refund removed", service.removeRefund(clientId, id, user(request)));
    }

    @Operation(summary = "Delete an order")
    @DeleteMapping("/orders/{id}")
    public CommonView deleteOrder(@RequestParam(required = false) String clientId, @PathVariable String id) {
        return new CommonView(200, "Order deleted", service.deleteOrder(clientId, id));
    }

    // ---------------------------------------------------------------- products

    @Operation(summary = "Save a new product")
    @PostMapping(value = "/products", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView createProduct(@RequestParam(required = false) String clientId, @RequestBody(required = false) ProductInput in,
                                    HttpServletRequest request) {
        return new CommonView(200, "Product saved", service.createProduct(clientId, in, user(request)));
    }

    @Operation(summary = "Change a product (its orders get the new name, item number and link)")
    @PutMapping(value = "/products/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView updateProduct(@RequestParam(required = false) String clientId, @PathVariable String id,
                                    @RequestBody(required = false) ProductInput in, HttpServletRequest request) {
        return new CommonView(200, "Product saved", service.updateProduct(clientId, id, in, user(request)));
    }

    @Operation(summary = "Delete a product and all its orders")
    @DeleteMapping("/products/{id}")
    public CommonView deleteProduct(@RequestParam(required = false) String clientId, @PathVariable String id) {
        return new CommonView(200, "Product deleted", service.deleteProduct(clientId, id));
    }

    // ---------------------------------------------------------------- readings

    @Operation(summary = "Save the last AliExpress price / stock reading of a product")
    @PutMapping(value = "/readings/{productId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView saveReading(@RequestParam(required = false) String clientId, @PathVariable String productId,
                                  @RequestBody(required = false) DropshipReading in, HttpServletRequest request) {
        return new CommonView(200, "Reading saved", service.saveReading(clientId, productId, in, user(request)));
    }

}
