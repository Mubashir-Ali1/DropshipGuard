package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.entity.DropshipProfitRules;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** Per-client profit formula of dropshipping orders (which columns count, extra costs, refunds). */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(URIs.BASE + "/dropship/profit-formula")
@Access
public class DropshipProfitFormulaController {

    private final DropshipProfitFormulaService service;

    public DropshipProfitFormulaController(DropshipProfitFormulaService service) {
        this.service = service;
    }

    /** revision = the revision the page loaded; a save from an older one is refused with 409. */
    public record SaveRequest(String clientId, DropshipProfitRules rules, Long revision) {
    }

    @Operation(summary = "Profit formula of a client's dropshipping orders (default if never changed)")
    @Needs(Perm.ANYONE)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView get(@RequestParam(required = false) String clientId) {
        DropshipProfitFormulaService.View v = service.get(clientId);
        return new CommonView(200, v.isDefault() ? "Default profit formula" : "Custom profit formula", v);
    }

    @Operation(summary = "Save a client's profit formula")
    @Needs(Perm.PROFIT_FORMULA)
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView save(@RequestBody(required = false) SaveRequest req) {
        if (req == null) {
            throw BusinessException.badRequest("Send the profit formula to save.");
        }
        DropshipProfitFormulaService.View v = service.save(req.clientId(), req.rules(), req.revision());
        return new CommonView(200, v.isDefault() ? "Profit formula is back to the default" : "Profit formula saved", v);
    }

    @Operation(summary = "Reset a client's profit formula to the default (undo stays available)")
    @Needs(Perm.PROFIT_FORMULA)
    @DeleteMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView reset(@RequestParam(required = false) String clientId, @RequestParam(required = false) Long revision) {
        return new CommonView(200, "Profit formula is back to the default", service.reset(clientId, revision));
    }
}
