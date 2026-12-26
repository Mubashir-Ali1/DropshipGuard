package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.auth.TeamRoleService;
import org.example.Service.auth.TeamRoleService.RoleInput;
import org.example.Service.auth.TeamRoleService.RoleView;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.config.access.Access;
import org.example.config.access.Access.Rule;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** My team → Roles: what each kind of team member may do and see. Team members can't call any of this. */
@RestController
@org.springframework.web.bind.annotation.CrossOrigin(origins = "*")
@Tag(name = "Team")
@Access(Rule.MANAGER)
@RequestMapping(value = URIs.BASE + "/team/roles", produces = MediaType.APPLICATION_JSON_VALUE)
public class TeamRoleController {

    private final TeamRoleService roles;

    public TeamRoleController(TeamRoleService roles) {
        this.roles = roles;
    }

    @Operation(summary = "Your team's roles, plus every permission (grouped) for the role editor",
            description = "The first call adds the ready-made roles: Order entry, Stock keeper, Manager, Viewer.")
    @GetMapping
    public CommonView list(HttpServletRequest http) {
        return new CommonView(200, "Roles", roles.list(AuthInterceptor.current(http)));
    }

    @Operation(summary = "Add a role", description = "Permissions that others need are added (e.g. adding orders needs seeing them).")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView create(@RequestBody(required = false) RoleInput in, HttpServletRequest http) {
        RoleView r = roles.create(AuthInterceptor.current(http), in);
        return new CommonView(200, "Role " + r.name() + " added", r);
    }

    @Operation(summary = "Change a role", description = "Its members get the new permissions at their next click.")
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView update(@PathVariable String id, @RequestBody(required = false) RoleInput in, HttpServletRequest http) {
        RoleView r = roles.update(AuthInterceptor.current(http), id, in);
        return new CommonView(200, "Role " + r.name() + " saved", r);
    }

    @Operation(summary = "Delete a role", description = "Refused while team members have it.")
    @DeleteMapping("/{id}")
    public CommonView delete(@PathVariable String id, HttpServletRequest http) {
        roles.delete(AuthInterceptor.current(http), id);
        return new CommonView(200, "Role deleted", null);
    }
}
