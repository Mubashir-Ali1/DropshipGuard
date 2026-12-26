package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.StockService;
import org.example.Util.URIs;
import org.example.bean.requests.AddBatchReqParam;
import org.example.common.CommonView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(URIs.BASE + URIs.STOCK)
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access
public class StockController {

    private final StockService stockService;
    private final org.example.Service.StockDashboardService dashboardService;

    @Operation(summary = "Stock dashboard",
            description = "Sales, profit, stock value, turnover, GMROI, sell-through, aging, ABC and what needs attention. "
                    + "Dates are inclusive (yyyy-MM-dd); default is the last 15 days.")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = "/dashboard", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> dashboard(
            @RequestHeader String zone, @RequestParam String clientId,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to) {
        return new ResponseEntity<>(dashboardService.getDashboard(zone, clientId, from, to), HttpStatus.OK);
    }

    @Operation(summary = "All clients overview",
            description = "Every client of the user side by side with a 0-100 health score and the reasons behind it. "
                    + "Dates are inclusive (yyyy-MM-dd); default is the last 15 days.")
    @Needs({Perm.DROP_VIEW, Perm.STOCK_VIEW})
    @GetMapping(value = "/overview", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> overview(
            @RequestHeader String zone, @RequestParam String userId,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate from,
            @RequestParam(required = false) @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate to,
            jakarta.servlet.http.HttpServletRequest http) {
        // A team member sees their VA's clients, only the ones they were given.
        org.example.Service.auth.AuthService.AuthUser me = org.example.config.AuthInterceptor.current(http);
        return new ResponseEntity<>(dashboardService.getOverview(zone, me.member() ? me.vaId() : userId, from, to, me.clientIds()), HttpStatus.OK);
    }

    @Operation(summary = "Add stock batch", description = "Record a new purchase of an item. Orders waiting for stock are filled from it first.")
    @Needs(Perm.ITEMS)
    @PostMapping(value = URIs.BATCH + URIs.CREATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> addBatch(@RequestHeader String zone, @RequestBody AddBatchReqParam req) {
        return new ResponseEntity<>(stockService.addBatch(zone, req), HttpStatus.OK);
    }

    @Operation(summary = "Get batch by ID")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.BATCH + URIs.GET_BY_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getBatchById(@RequestHeader String zone, @RequestParam String batchId) {
        return new ResponseEntity<>(stockService.getBatchById(zone, batchId), HttpStatus.OK);
    }

    @Operation(summary = "Get batches of an item", description = "Oldest first (the order stock is sold in)")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.BATCH + URIs.GET_BY_ITEM_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getBatchesByItemId(@RequestHeader String zone, @RequestParam String itemId) {
        return new ResponseEntity<>(stockService.getBatchesByItemId(zone, itemId), HttpStatus.OK);
    }

    @Operation(summary = "Update batch", description = "Quantity cannot go below units already sold. A cost change re-prices the orders that used this batch.")
    @Needs(Perm.ITEMS)
    @PutMapping(value = URIs.BATCH + URIs.UPDATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateBatch(@RequestHeader String zone, @RequestParam String batchId,
                                                  @RequestBody AddBatchReqParam req) {
        return new ResponseEntity<>(stockService.updateBatch(zone, batchId, req), HttpStatus.OK);
    }

    @Operation(summary = "Delete batch", description = "Only batches with nothing sold can be deleted")
    @Needs(Perm.ITEMS)
    @DeleteMapping(value = URIs.BATCH + URIs.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteBatch(@RequestHeader String zone, @RequestParam String batchId) {
        return new ResponseEntity<>(stockService.deleteBatch(zone, batchId), HttpStatus.OK);
    }

    @Operation(summary = "Stock summary of a client", description = "Per-item stock, value and status, plus totals")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.SUMMARY, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getStockSummary(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(stockService.getStockSummary(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Stock alerts of a client", description = "Low stock, out of stock and oversold notifications, newest first")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.ALERTS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getAlerts(@RequestHeader String zone, @RequestParam String clientId,
                                                @RequestParam(defaultValue = "false") boolean unreadOnly) {
        return new ResponseEntity<>(stockService.getAlerts(zone, clientId, unreadOnly), HttpStatus.OK);
    }

    @Operation(summary = "Mark an alert as read")
    @Needs(Perm.STOCK_VIEW)
    @PutMapping(value = URIs.ALERTS + "/mark-read", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> markAlertRead(@RequestHeader String zone, @RequestParam String alertId) {
        return new ResponseEntity<>(stockService.markAlertRead(zone, alertId), HttpStatus.OK);
    }

    @Operation(summary = "Mark all alerts of a client as read")
    @Needs(Perm.STOCK_VIEW)
    @PutMapping(value = URIs.ALERTS + "/mark-all-read", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> markAllAlertsRead(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(stockService.markAllAlertsRead(zone, clientId), HttpStatus.OK);
    }
}
