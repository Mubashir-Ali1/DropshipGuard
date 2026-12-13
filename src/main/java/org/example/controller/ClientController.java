package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.ClientService;
import org.example.Service.ProfitFormulaService;
import org.example.bean.requests.ProfitFormulaReqParam;
import org.example.Util.URIs;
import org.example.bean.requests.AddClientReqParam;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.Service.auth.AuthService.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import org.example.enums.ClientSchedulerEmailTime;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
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
public class ClientController {

    private final ClientService clientService;
    private final ProfitFormulaService profitFormulaService;
    private final Logger LOG = LoggerFactory.getLogger(ClientController.class);

    @Operation(summary = "Create client", description = "Register a new client")
    @PostMapping(value = URIs.CLIENT + URIs.CREATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> createClient(
            @RequestHeader String zone,
            @RequestBody AddClientReqParam addClientReqParam, HttpServletRequest http) {
        // A new client always belongs to whoever is signed in.
        addClientReqParam.setUserId(AuthInterceptor.current(http).id());
        return new ResponseEntity<>(clientService.createClient(zone, addClientReqParam), HttpStatus.OK);
    }

    @Operation(summary = "Get client by ID", description = "Fetch a single client by their ID")
    @GetMapping(value =  URIs.CLIENT + URIs.GET_BY_ID, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getClientById(
            @RequestHeader String zone,
            @RequestParam String clientId) {
        return new ResponseEntity<>(clientService.getClientById(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Get all clients", description = "Fetch all registered clients")
    @GetMapping(value = URIs.CLIENT + URIs.ALL, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getAllClients(@RequestHeader String zone, @RequestParam(required = false) String userId,
                                                    HttpServletRequest http) {
        // A VA only ever sees their own clients; the owner may ask for anyone (no userId = their own).
        AuthUser who = AuthInterceptor.current(http);
        if (!who.owner() || userId == null || userId.isBlank()) {
            userId = who.id();
        }
        return new ResponseEntity<>(clientService.getAllClients(zone, userId), HttpStatus.OK);
    }

    @Operation(summary = "Update client", description = "Update an existing client's details")
    @PutMapping(value = URIs.CLIENT + URIs.UPDATE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> updateClient(
            @RequestHeader String zone,
            @RequestParam String clientId,
            @RequestBody AddClientReqParam addClientReqParam) {
        return new ResponseEntity<>(clientService.updateClient(zone, clientId, addClientReqParam), HttpStatus.OK);
    }

    @Operation(summary = "Delete client", description = "Delete a client by their ID")
    @DeleteMapping(value = URIs.CLIENT + URIs.DELETE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> deleteClient(
            @RequestHeader String zone,
            @RequestParam String clientId) {
        return new ResponseEntity<>(clientService.deleteClient(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Get schedule email time options", description = "Fetch all available client scheduler email time options")
    @GetMapping(value = URIs.CLIENT + "/schedule-email-times", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getScheduleEmailTimes() {
        List<Map<String, Object>> options = Arrays.stream(ClientSchedulerEmailTime.values())
                .map(e -> Map.of(
                        "id", (Object) e.getId(),
                        "name", e.name(),
                        "label", e.getLabel(),
                        "days", e.getDays()
                ))
                .toList();
        return new ResponseEntity<>(new CommonView(200, "Schedule email times fetched successfully", options), HttpStatus.OK);
    }

    @Operation(summary = "Get profit formula", description = "The client's profit formula, the default formula and the variables a formula may use")
    @GetMapping(value = URIs.CLIENT + URIs.PROFIT_FORMULA, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> getProfitFormula(@RequestHeader String zone, @RequestParam String clientId) {
        return new ResponseEntity<>(profitFormulaService.getFormula(zone, clientId), HttpStatus.OK);
    }

    @Operation(summary = "Save profit formula", description = "Blank formula resets to the default. recalculateOrders=true re-prices all existing orders of the client.")
    @PutMapping(value = URIs.CLIENT + URIs.PROFIT_FORMULA, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> saveProfitFormula(
            @RequestHeader String zone,
            @RequestParam String clientId,
            @RequestParam(defaultValue = "false") boolean recalculateOrders,
            @RequestBody ProfitFormulaReqParam req) {
        return new ResponseEntity<>(profitFormulaService.saveFormula(zone, clientId, req.getFormula(), recalculateOrders), HttpStatus.OK);
    }

    @Operation(summary = "Test profit formula", description = "Validates a formula and shows its result on sample values, without saving it")
    @PostMapping(value = URIs.CLIENT + URIs.PROFIT_FORMULA + "/test", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> testProfitFormula(@RequestHeader String zone, @RequestBody ProfitFormulaReqParam req) {
        return new ResponseEntity<>(profitFormulaService.testFormula(zone, req.getFormula()), HttpStatus.OK);
    }
}
