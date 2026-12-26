package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.today.AddOrderDraftService;
import org.example.Service.today.AddedTodayService;
import org.example.Service.dropship.DropshipProfitFiller;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.Service.auth.AuthService.AuthUser;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.format.DateTimeParseException;

/**
 * The Add order window's own data, always the caller's: today's added orders (/me/added-today) and unsaved forms
 * (/me/order-drafts — clientId is checked by {@link AuthInterceptor}).
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(value = URIs.BASE + "/me", produces = MediaType.APPLICATION_JSON_VALUE)
@Access
@Needs(Perm.ANYONE)
public class AddOrderWorkController {

    private final AddedTodayService today;
    private final AddOrderDraftService drafts;
    private final DropshipProfitFiller profits;

    public AddOrderWorkController(AddedTodayService today, AddOrderDraftService drafts, DropshipProfitFiller profits) {
        this.profits = profits;
        this.today = today;
        this.drafts = drafts;
    }

    public record DraftRequest(String draft) {
    }

    @Operation(summary = "Orders I added today (stock and dropshipping, all my clients), newest first")
    @GetMapping("/added-today")
    public CommonView addedToday(@RequestParam(required = false) String since, HttpServletRequest request) {
        Instant from;
        try {
            from = since == null ? null : Instant.parse(since.trim());
        } catch (DateTimeParseException e) {
            throw BusinessException.badRequest("Say from when: the start of today.");
        }
        AuthUser me = AuthInterceptor.current(request);
        // A member who was taken off a client no longer sees what they added there.
        var list = today.list(me.id(), from).stream().filter(e -> me.seesClient(e.clientId())).toList();
        profits.fill(list.stream().map(AddedTodayService.Entry::order).filter(java.util.Objects::nonNull).toList());
        return new CommonView(200, "Added today", list);
    }

    @Operation(summary = "My unsaved Add-order forms (kept for a day)")
    @GetMapping("/order-drafts")
    public CommonView listDrafts(HttpServletRequest request) {
        AuthUser me = AuthInterceptor.current(request);
        return new CommonView(200, "Drafts", drafts.list(me.id()).stream().filter(d -> me.seesClient(d.clientId())).toList());
    }

    @Operation(summary = "Keep what I typed for this client (empty removes it)")
    @PutMapping(value = "/order-drafts", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView saveDraft(@RequestParam(required = false) String clientId, @RequestBody(required = false) DraftRequest in,
                                HttpServletRequest request) {
        return new CommonView(200, "Draft kept", drafts.save(AuthInterceptor.current(request).id(), clientId, in == null ? null : in.draft()));
    }

    @Operation(summary = "Forget what I typed for this client")
    @DeleteMapping("/order-drafts")
    public CommonView deleteDraft(@RequestParam(required = false) String clientId, HttpServletRequest request) {
        drafts.delete(AuthInterceptor.current(request).id(), clientId);
        return new CommonView(200, "Draft removed", null);
    }
}
