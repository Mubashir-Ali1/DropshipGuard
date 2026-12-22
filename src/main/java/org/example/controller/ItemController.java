package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.example.config.access.Access.Rule;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.ItemService;
import org.example.Util.URIs;
import org.example.bean.requests.AddItemReqParam;
import org.example.common.CommonView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(URIs.BASE)
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access
public class ItemController {

    private final ItemService itemService;
    private final Logger LOG = LoggerFactory.getLogger(ItemController.class);

    @Operation(summary = "Create item", description = "Register a new item")
    @Needs(Perm.ITEMS)
    @PostMapping(value = URIs.STOCK + URIs.ITEM + URIs.CREATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> createItem(
            @RequestHeader String zone,
            @RequestBody AddItemReqParam addItemReqParam) {
        return new ResponseEntity<>(itemService.createItem(zone, addItemReqParam), HttpStatus.OK);
    }

    @Operation(summary = "Get item by ID", description = "Fetch a single item by its ID")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.ITEM + URIs.GET_BY_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getItemById(
            @RequestHeader String zone,
            @RequestParam String itemId) {
        return new ResponseEntity<>(itemService.getItemById(zone, itemId), HttpStatus.OK);
    }

    @Operation(summary = "Get all items", description = "Fetch all registered items")
    @Access(Rule.OWNER)
    @GetMapping(value = URIs.ITEM + URIs.GET_ALL, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getAllItems(@RequestHeader String zone) {
        return new ResponseEntity<>(itemService.getAllItems(zone), HttpStatus.OK);
    }

    @Operation(summary = "Update item", description = "Update an existing item's details")
    @Needs(Perm.ITEMS)
    @PutMapping(value = URIs.ITEM + URIs.UPDATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateItem(
            @RequestHeader String zone,
            @RequestParam String itemId,
            @RequestBody AddItemReqParam addItemReqParam) {
        return new ResponseEntity<>(itemService.updateItem(zone, itemId, addItemReqParam), HttpStatus.OK);
    }

    @Operation(summary = "Delete item", description = "Delete an item by its ID")
    @Needs(Perm.ITEMS)
    @DeleteMapping(value = URIs.ITEM + URIs.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteItem(
            @RequestHeader String zone,
            @RequestParam String itemId) {
        return new ResponseEntity<>(itemService.deleteItem(zone, itemId), HttpStatus.OK);
    }

    @Operation(summary = "Get items by client ID", description = "Fetch all items belonging to a specific client")
    @Needs(Perm.STOCK_VIEW)
    @GetMapping(value = URIs.ITEM + URIs.GET_BY_CLIENT_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getItemsByClientId(
            @RequestHeader String zone,
            @RequestParam String clientId) {
        return new ResponseEntity<>(itemService.getItemsByClientId(zone, clientId), HttpStatus.OK);
    }
}
