package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.capture.CaptureReading;
import org.example.Service.capture.CaptureService;
import org.example.Service.capture.CaptureService.SaveRequest;
import org.example.Service.capture.CaptureViews.CheckView;
import org.example.Service.capture.CaptureViews.SaveView;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The order capture extension's calls (docs/EXTENSION-DESIGN.md, sections 9, 10 and 13.5). The extension sends what it
 * read on a marketplace order page; the rules (sorting the money lines, splitting, routing, duplicates) run here.
 * A team member needs a role that sees orders (check) or adds / changes them (save); what they may do with each item
 * is decided again per order inside the service.
 */
@RestController
@CrossOrigin(origins = "*")
@Tag(name = "Order capture")
@Access
@RequestMapping(value = URIs.BASE + "/capture", produces = MediaType.APPLICATION_JSON_VALUE)
public class CaptureController {

    private final CaptureService capture;

    public CaptureController(CaptureService capture) {
        this.capture = capture;
    }

    @Operation(summary = "Check an order page", description = "What the panel shows for the page that was read: which client, each item's "
            + "state (new, saved, changed, needs a choice ...) and the order as it would be saved. Saves nothing.")
    @Needs({Perm.DROP_VIEW, Perm.STOCK_VIEW})
    @PostMapping("/check")
    public CommonView check(@RequestBody CaptureReading reading, HttpServletRequest http) {
        CheckView v = capture.check(AuthInterceptor.current(http), reading);
        return new CommonView(200, v.message() == null ? "OK" : v.message(), v);
    }

    @Operation(summary = "Which orders of an orders list page are in the app", description = "For the marks on the Seller Hub "
            + "orders list: each order number → IN_APP, IGNORED or NOT_IN_APP. Answers nothing else about the orders.")
    @Needs({Perm.DROP_VIEW, Perm.STOCK_VIEW})
    @PostMapping("/known")
    public CommonView known(@RequestBody CaptureService.KnownRequest req, HttpServletRequest http) {
        CaptureService.KnownView v = capture.known(AuthInterceptor.current(http), req);
        return new CommonView(200, v.message() == null ? "OK" : v.message(), v);
    }

    @Operation(summary = "Save an order page", description = "action SAVE (default) creates or updates the items as chosen, "
            + "LINK_STORE links the page's store to clientId, IGNORE / UNIGNORE hide the order from the extension. "
            + "Each item is saved on its own; the answer has each item's result and the page checked again.")
    @Needs({Perm.DROP_ADD, Perm.DROP_EDIT, Perm.STOCK_ADD, Perm.STOCK_EDIT, Perm.CLIENT_SETTINGS})
    @PostMapping("/save")
    public CommonView save(@RequestBody SaveRequest req, HttpServletRequest http) {
        SaveView v = capture.save(AuthInterceptor.current(http), req);
        long failed = v.results().stream().filter(r -> !r.ok()).count();
        String msg = v.results().isEmpty() ? "Saved" : failed == 0 ? "Saved" : failed == v.results().size() ? "Nothing was saved"
                : failed + " of " + v.results().size() + " items weren't saved";
        return new CommonView(200, msg, v);
    }
}
