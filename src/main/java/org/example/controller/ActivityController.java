package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.team.ActivityService;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.config.access.Access;
import org.example.config.access.Access.Rule;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;

/** My team → Activity: who did what in the VA's workspace. Team members can't call it. */
@RestController
@org.springframework.web.bind.annotation.CrossOrigin(origins = "*")
@Tag(name = "Team")
@Access(Rule.MANAGER)
@RequestMapping(value = URIs.BASE + "/team/activity", produces = MediaType.APPLICATION_JSON_VALUE)
public class ActivityController {

    private final ActivityService activity;

    public ActivityController(ActivityService activity) {
        this.activity = activity;
    }

    @Operation(summary = "The activity log, newest first, 50 at a time",
            description = "Filters: personId (one person), clientId, area (DROPSHIP, STOCK, PURCHASES, ITEMS, CLIENTS, TEAM), "
                    + "from/to (days in the zone header). before: the time of the last entry shown, for the next 50.")
    @GetMapping
    public CommonView list(@RequestParam(name = "personId", required = false) String userId,
                           @RequestParam(required = false) String clientId,
                           @RequestParam(required = false) String area,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                           @RequestParam(required = false) Instant before,
                           @RequestHeader(value = "zone", required = false) String zone,
                           HttpServletRequest http) {
        return new CommonView(200, "Activity", activity.list(AuthInterceptor.current(http), userId, clientId, area, from, to, before, zone));
    }
}
