package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import org.example.Service.clientsheet.ClientSheetService;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.entity.ClientSheetLayout;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/** Saved layouts of the Client Excel Sheet: sheets, columns and their order, per client (or for all clients). */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(URIs.BASE + "/client-sheet")
@Access
public class ClientSheetController {

    private final ClientSheetService service;

    public ClientSheetController(ClientSheetService service) {
        this.service = service;
    }

    /** revision = the revision the dialog loaded; a save from an older one is refused with 409. */
    public record SaveRequest(String clientId, ClientSheetLayout layout, Long revision, Boolean applyToAll) {
    }

    @Operation(summary = "A client's Excel sheet layout (its own, else the user's default, else none)")
    @Needs(Perm.ANYONE)
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView get(@RequestParam(required = false) String clientId) {
        ClientSheetService.View v = service.get(clientId);
        String msg = switch (v.source()) {
            case CLIENT -> "Saved layout of this client";
            case DEFAULT -> "Your default layout";
            default -> "No layout saved yet";
        };
        return new CommonView(200, msg, v);
    }

    @Operation(summary = "Save a client's Excel sheet layout, optionally for every client of the user")
    @Needs(Perm.EXPORT)
    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView save(@RequestBody(required = false) SaveRequest req, jakarta.servlet.http.HttpServletRequest http) {
        if (req == null) {
            throw BusinessException.badRequest("Send the sheet layout to save.");
        }
        boolean all = Boolean.TRUE.equals(req.applyToAll());
        if (all && org.example.config.AuthInterceptor.current(http).member()) {
            // "Every client" means every client of the VA, also ones the member doesn't work on.
            throw org.example.common.AuthException.forbidden("Only your VA can save a layout for every client. Save it for this client instead.");
        }
        ClientSheetService.View v = service.save(req.clientId(), req.layout(), req.revision(), all);
        String msg = all ? "Layout saved for all " + (v.appliedTo() + 1) + " clients" : "Layout saved for " + v.clientName();
        return new CommonView(200, msg, v);
    }

    @Operation(summary = "Forget a client's own layout (it uses the default again)")
    @Needs(Perm.EXPORT)
    @DeleteMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView reset(@RequestParam(required = false) String clientId, @RequestParam(required = false) Long revision) {
        ClientSheetService.View v = service.reset(clientId, revision);
        return new CommonView(200, v.source() == ClientSheetService.Source.DEFAULT ? "Back to your default layout" : "Back to the suggested layout", v);
    }
}
