package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.example.config.access.Access.Kind;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.pricetracker.PriceTrackerMath;
import org.example.Service.pricetracker.PriceTrackerService;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.SlidingWindowLimiter;
import org.example.config.AdminKeyInterceptor;
import org.example.entity.PriceSnapshot;
import org.example.entity.TrackedProduct;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.TreeSet;

/**
 * Price tracker: AliExpress products a client watches, with full history. Up to {@code max-auto-per-client} per client
 * are auto-tracked (re-checked every 6/12/24 hours); the rest are manual ("Check now").
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(URIs.BASE + "/dropship/price-tracker")
@Access(id = Kind.TRACKER)
@Needs(Perm.PRICE_TRACKER)
public class PriceTrackerController {

    private final PriceTrackerService service;
    /** "Add" and "Check now" call AliExpress: keep one browser from hammering it. */
    private final SlidingWindowLimiter perIp = new SlidingWindowLimiter(30, 60_000L);

    public PriceTrackerController(PriceTrackerService service) {
        this.service = service;
    }

    public record ListView(List<TrackedProduct> trackers, boolean aliexpressConnected, int maxPerClient, int maxAutoPerClient, long autoCount,
                           List<Integer> intervals) {
    }

    /** autoTrack: true/missing = auto if a slot is free (else added as manual), false = manual. */
    public record AddRequest(String clientId, String ref, Integer intervalHours, String country, String currency, BigDecimal targetPrice, String note,
                             Boolean autoTrack) {
    }

    /** swapWithId: when turning auto-tracking on with every slot taken, this auto-tracked product becomes manual. */
    public record UpdateRequest(String clientId, Integer intervalHours, Boolean autoTrack, String swapWithId, BigDecimal targetPrice,
                                Boolean clearTarget, String note) {
    }

    public record UpdateView(TrackedProduct tracker, TrackedProduct swapped) {
    }

    public record CheckView(TrackedProduct tracker, String tone) {
    }

    @Operation(summary = "Tracked products of a client (latest reading on each)")
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView list(@RequestParam(required = false) String clientId) {
        List<TrackedProduct> list = service.list(clientId);
        return new CommonView(200, list.isEmpty() ? "No tracked products yet" : list.size() + " tracked product(s)",
                new ListView(list, service.aliExpressConnected(), service.maxPerClient(), service.maxAutoPerClient(),
                        list.stream().filter(t -> Boolean.TRUE.equals(t.getAutoTrack())).count(), List.copyOf(new TreeSet<>(PriceTrackerMath.INTERVALS))));
    }

    @Operation(summary = "Start tracking a product", description = "ref = AliExpress link or product number; intervalHours = 6, 12 or 24; "
            + "autoTrack = false for manual. Country and currency default to the client's. The first check runs straight away.")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView add(@RequestBody(required = false) AddRequest req, HttpServletRequest http) {
        if (req == null) {
            throw BusinessException.badRequest("Paste the AliExpress product link.");
        }
        limit(http);
        PriceTrackerService.Result r = service.add(req.clientId(), req.ref(), req.intervalHours(), req.country(), req.currency(), req.targetPrice(), req.note(),
                req.autoTrack());
        return new CommonView(200, r.message(), new CheckView(r.tracker(), r.tone()));
    }

    @Operation(summary = "Change schedule, auto/manual, target price or note")
    @PatchMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView update(@PathVariable String id, @RequestBody(required = false) UpdateRequest req) {
        if (req == null) {
            throw BusinessException.badRequest("Nothing to change.");
        }
        PriceTrackerService.UpdateResult r = service.update(req.clientId(), id, req.intervalHours(), req.autoTrack(), req.swapWithId(),
                req.targetPrice(), req.clearTarget(), req.note());
        return new CommonView(200, r.message(), new UpdateView(r.tracker(), r.swapped()));
    }

    @Operation(summary = "Check a product now")
    @PostMapping(value = "/{id}/check", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView checkNow(@PathVariable String id, @RequestParam(required = false) String clientId, HttpServletRequest http) {
        limit(http);
        PriceTrackerService.Result r = service.checkNow(clientId, id);
        return new CommonView(200, r.message(), new CheckView(r.tracker(), r.tone()));
    }

    @Operation(summary = "Stop tracking (deletes its history)")
    @DeleteMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView delete(@PathVariable String id, @RequestParam(required = false) String clientId) {
        service.delete(clientId, id);
        return new CommonView(200, "Stopped tracking", null);
    }

    @Operation(summary = "Price history of a tracked product, newest first", description = "before = ISO time for the next page.")
    @GetMapping(value = "/{id}/history", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView history(@PathVariable String id, @RequestParam(required = false) String clientId,
                              @RequestParam(defaultValue = "50") int limit, @RequestParam(required = false) String before) {
        Instant b = null;
        if (before != null && !before.isBlank()) {
            try {
                b = Instant.parse(before.trim());
            } catch (DateTimeParseException e) {
                throw BusinessException.badRequest("\"before\" must be a date-time like 2026-12-01T10:00:00Z.");
            }
        }
        List<PriceSnapshot> rows = service.history(clientId, id, limit, b);
        return new CommonView(200, rows.size() + " reading(s)", rows);
    }

    private void limit(HttpServletRequest http) {
        if (!perIp.tryAcquire(AdminKeyInterceptor.clientIp(http))) {
            throw new BusinessException(429, "Too many price checks in a short time. Wait a minute and try again.");
        }
    }
}
