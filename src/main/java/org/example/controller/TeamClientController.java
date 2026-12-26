package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.auth.TeamService;
import org.example.Service.auth.TeamService.ClientTeamInput;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.config.access.Access;
import org.example.config.access.Access.Rule;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Who works on a client, set from the client's side. The {clientId} path variable is checked like every clientId:
 * only the VA who owns the client gets here. Team members can't call any of this.
 */
@RestController
@org.springframework.web.bind.annotation.CrossOrigin(origins = "*")
@Tag(name = "Team")
@Access(Rule.MANAGER)
@RequestMapping(value = URIs.BASE + "/team/clients", produces = MediaType.APPLICATION_JSON_VALUE)
public class TeamClientController {

    private final TeamService team;

    public TeamClientController(TeamService team) {
        this.team = team;
    }

    @Operation(summary = "Choose which team members work on this client",
            description = "memberIds = everyone who should have it; the rest lose it. Returns the whole team again.")
    @PutMapping(value = "/{clientId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView set(@PathVariable String clientId, @RequestBody(required = false) ClientTeamInput in, HttpServletRequest http) {
        return new CommonView(200, "Saved", team.setClientTeam(AuthInterceptor.current(http), clientId, in));
    }
}
