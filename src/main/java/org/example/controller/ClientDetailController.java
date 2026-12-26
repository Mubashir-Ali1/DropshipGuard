package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.example.Service.impl.ClientDetailService;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping(URIs.BASE + URIs.CLIENT)
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
@Access
public class ClientDetailController {

    private final ClientDetailService detailService;

    @Operation(summary = "Client details",
            description = "One client for one period, stock and dropshipping together: totals and the split, health score, chart, "
                    + "what needs attention, best and loss-making products, latest orders and insights. "
                    + "Dates are inclusive (yyyy-MM-dd); default is the last 15 days; at most a year.")
    @Needs({Perm.DROP_VIEW, Perm.STOCK_VIEW})
    @GetMapping(value = "/detail", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> detail(
            @RequestHeader(required = false) String zone, @RequestParam String clientId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return new ResponseEntity<>(detailService.getDetail(zone, clientId, from, to), HttpStatus.OK);
    }
}
