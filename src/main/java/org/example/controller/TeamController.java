package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.auth.AuthService.CredentialResult;
import org.example.Service.auth.AuthService.UserView;
import org.example.Service.auth.TeamService;
import org.example.Service.auth.TeamService.MemberInput;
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

import java.util.List;

/** My team: a VA (or the owner) manages the people who help them. Team members can't call any of this. */
@RestController
@org.springframework.web.bind.annotation.CrossOrigin(origins = "*")
@Tag(name = "Team")
@Access(Rule.MANAGER)
@RequestMapping(value = URIs.BASE + "/team/members", produces = MediaType.APPLICATION_JSON_VALUE)
public class TeamController {

    private final TeamService team;

    public TeamController(TeamService team) {
        this.team = team;
    }

    @Operation(summary = "Your team members (removed ones are not listed)")
    @GetMapping
    public CommonView list(HttpServletRequest http) {
        List<UserView> list = team.list(AuthInterceptor.current(http));
        return new CommonView(200, list.isEmpty() ? "No team members yet" : list.size() + " team member(s)", list);
    }

    @Operation(summary = "Add a team member", description = "Blank password = a temporary one is made and returned once. "
            + "The member picks their own at first sign-in. One email = one account (a person is in one team only).")
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView add(@RequestBody(required = false) MemberInput in, HttpServletRequest http) {
        CredentialResult r = team.add(AuthInterceptor.current(http), in);
        return new CommonView(200, r.user().name() + " is on your team", r);
    }

    @Operation(summary = "Change a member's details, or switch them off / on (active)")
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView update(@PathVariable String id, @RequestBody(required = false) MemberInput in, HttpServletRequest http) {
        return new CommonView(200, "Saved", team.update(AuthInterceptor.current(http), id, in));
    }

    @Operation(summary = "New temporary password for a member (they are signed out everywhere)")
    @PostMapping("/{id}/reset-password")
    public CommonView resetPassword(@PathVariable String id, HttpServletRequest http) {
        return new CommonView(200, "New temporary password made", team.resetPassword(AuthInterceptor.current(http), id));
    }

    @Operation(summary = "Sign a member out on every device")
    @PostMapping("/{id}/sign-out")
    public CommonView signOut(@PathVariable String id, HttpServletRequest http) {
        team.signOut(AuthInterceptor.current(http), id);
        return new CommonView(200, "Signed out everywhere", null);
    }

    @Operation(summary = "Move all of a member's clients to another member", description = "switchOff: also switch the first member off.")
    @PostMapping(value = "/{id}/handover", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView handover(@PathVariable String id, @RequestBody(required = false) TeamService.HandoverInput in, HttpServletRequest http) {
        return new CommonView(200, "Clients handed over", team.handover(AuthInterceptor.current(http), id, in));
    }

    @Operation(summary = "Team overview: orders added today and this week, last active, clients per member")
    @GetMapping("/overview")
    public CommonView overview(@org.springframework.web.bind.annotation.RequestHeader(value = "zone", required = false) String zone,
                               HttpServletRequest http) {
        return new CommonView(200, "Team overview", team.overview(AuthInterceptor.current(http), zone));
    }

    @Operation(summary = "Remove a member from the team", description = "They can't sign in any more; the work they did keeps their name.")
    @DeleteMapping("/{id}")
    public CommonView remove(@PathVariable String id, HttpServletRequest http) {
        team.remove(AuthInterceptor.current(http), id);
        return new CommonView(200, "Removed from your team", null);
    }
}
