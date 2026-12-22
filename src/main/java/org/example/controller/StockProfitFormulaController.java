package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.Service.dropship.DropshipProfitFormulaService.Scope;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.entity.DropshipProfitRules;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/**
 * Per-client profit formula of stock orders (which columns count and extra costs).
 * Saving it recalculates the profit stored on every stock order of the client.
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(URIs.BASE + "/stock-orders/profit-formula")
@Access
public class StockProfitFormulaController {

    private final DropshipProfitFormulaService service;

    public StockProfitFormulaController(DropshipProfitFormulaService service) {
        this.service = service;
    }

    /** revision = the revision the page loaded; a save from an older one is refused with 409. */
    public record SaveRequest(String clientId, DropshipProfitRules rules, Long revision) {
    }

    @Operation(summary = "Profit formula of a client's stock orders (default if never changed)")
    @Needs(Perm.ANYONE)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView get(@RequestParam(required = false) String clientId) {
        DropshipProfitFormulaService.View v = service.get(Scope.STOCK, clientId);
        return new CommonView(200, v.isDefault() ? "Default profit formula" : "Custom profit formula", v);
    }

    @Operation(summary = "Save a client's stock profit formula and recalculate its orders")
    @Needs(Perm.PROFIT_FORMULA)
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView save(@RequestBody(required = false) SaveRequest req) {
        if (req == null) {
            throw BusinessException.badRequest("Send the profit formula to save.");
        }
        DropshipProfitFormulaService.View v = service.save(Scope.STOCK, req.clientId(), req.rules(), req.revision());
        return new CommonView(200, message(v, v.isDefault() ? "Profit formula is back to the default" : "Profit formula saved"), v);
    }

    @Operation(summary = "Reset a client's stock profit formula to the default (undo stays available)")
    @Needs(Perm.PROFIT_FORMULA)
    @DeleteMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView reset(@RequestParam(required = false) String clientId, @RequestParam(required = false) Long revision) {
        DropshipProfitFormulaService.View v = service.reset(Scope.STOCK, clientId, revision);
        return new CommonView(200, message(v, "Profit formula is back to the default"), v);
    }

    private static String message(DropshipProfitFormulaService.View v, String head) {
        int n = v.recalculatedOrders();
        return n > 0 ? head + " · profit recalculated on " + n + " order" + (n == 1 ? "" : "s") : head;
    }
}
