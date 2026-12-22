package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.ReorderService;
import org.example.Util.URIs;
import org.example.bean.requests.ReorderItemSettingsReqParam;
import org.example.bean.requests.ReorderSettingsReqParam;
import org.example.common.CommonView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(URIs.BASE + URIs.REORDER)
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access
public class ReorderController {

    private final ReorderService service;

    @Operation(summary = "Reorder suggestions",
            description = "For every item: sales rate, days of stock left, supplier delivery time, order-by date and suggested quantity")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.SUGGESTIONS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> suggestions(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(service.getSuggestions(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Reorder counts", description = "Items to order now and soon, for badges")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.COUNT, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> count(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(service.getCount(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Reorder settings of a client")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.SETTINGS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> settings(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(service.getSettings(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Update reorder settings", description = "Sales period, default delivery time, safety days and days to cover")
    @Needs(Perm.REORDER)
    @PutMapping(value = URIs.SETTINGS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateSettings(@RequestHeader String zone, @RequestParam String clientId,
                                                     @RequestBody ReorderSettingsReqParam req) {
        return new ResponseEntity<>(service.updateSettings(zone, clientId, req), HttpStatus.OK);
    }

    @Operation(summary = "Update one item's reorder settings", description = "Override delivery time, safety or cover days, or leave the item out")
    @Needs(Perm.REORDER)
    @PutMapping(value = URIs.ITEM_SETTINGS, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateItemSettings(@RequestHeader String zone, @RequestParam String clientId,
                                                         @RequestParam String itemId,
                                                         @RequestBody(required = false) ReorderItemSettingsReqParam req) {
        return new ResponseEntity<>(service.updateItemSettings(zone, clientId, itemId, req), HttpStatus.OK);
    }
}
