package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.example.config.access.Access.Rule;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.auth.AuthService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.example.config.AdminKeyInterceptor;
import org.example.config.AuthInterceptor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** Sign in / out, the signed-in user, and (owner only) the accounts of the team. There is no sign-up. */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(URIs.BASE + "/auth")
@Access
@Needs(Perm.ANYONE)
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    public record LoginRequest(String email, String password, Boolean remember) {
    }

    public record PasswordRequest(String currentPassword, String newPassword) {
    }

    public record UserRequest(String name, String email, String role, String password, Boolean active, String contactNumber) {
    }

    @Operation(summary = "Sign in", description = "Email + password. Returns a token for the Authorization header.")
    @Access(Rule.PUBLIC)
    @PostMapping(value = "/login", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> login(@RequestBody(required = false) LoginRequest req, HttpServletRequest http) {
        LoginRequest r = req == null ? new LoginRequest(null, null, false) : req;
        AuthService.LoginResult res = auth.login(r.email(), r.password(), Boolean.TRUE.equals(r.remember()),
                AdminKeyInterceptor.clientIp(http), http.getHeader("User-Agent"));
        return ResponseEntity.ok(new CommonView(200, "Welcome back, " + firstName(res.user().name()) + "!", res));
    }

    @Operation(summary = "Sign out (this browser)")
    @PostMapping(value = "/logout", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> logout(HttpServletRequest http) {
        auth.logout(AuthInterceptor.bearer(http));
        return ResponseEntity.ok(new CommonView(200, "Signed out"));
    }

    @Operation(summary = "The signed-in user and when the session ends")
    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> me(HttpServletRequest http) {
        AuthUser who = AuthInterceptor.current(http);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user", auth.me(who));
        out.put("expiresAt", auth.sessionExpiry(AuthInterceptor.bearer(http)));
        return ResponseEntity.ok(new CommonView(200, "OK", out));
    }

    @Operation(summary = "Change my password", description = "Other browsers are signed out; this one stays signed in.")
    @PostMapping(value = "/change-password", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> changePassword(@RequestBody PasswordRequest req, HttpServletRequest http) {
        AuthUser who = AuthInterceptor.current(http);
        return ResponseEntity.ok(new CommonView(200, "Your new password is saved.",
                auth.changePassword(who, req.currentPassword(), req.newPassword(), AuthInterceptor.bearer(http))));
    }

    public record ExtensionRequest(String label) {
    }

    @Operation(summary = "Connect the order capture extension", description = "Makes a token for the extension, shown once. "
            + "It can only read and save orders from order pages, and lasts until it is unused for 60 days (at most a year).")
    @PostMapping(value = "/extensions", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> connectExtension(@RequestBody(required = false) ExtensionRequest req, HttpServletRequest http) {
        AuthService.ExtensionToken t = auth.connectExtension(AuthInterceptor.current(http), req == null ? null : req.label(),
                AdminKeyInterceptor.clientIp(http), http.getHeader("User-Agent"));
        return ResponseEntity.ok(new CommonView(200, "Extension connected", t));
    }

    @Operation(summary = "My connected extensions")
    @GetMapping(value = "/extensions", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> extensions(HttpServletRequest http) {
        return ResponseEntity.ok(new CommonView(200, "OK", auth.extensions(AuthInterceptor.current(http))));
    }

    @Operation(summary = "Disconnect an extension", description = "Its next call is refused.")
    @DeleteMapping(value = "/extensions/{connection}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> disconnectExtension(@PathVariable String connection, HttpServletRequest http) {
        // Only the caller's own extensions can be found (the service looks them up by user).
        auth.disconnectExtension(AuthInterceptor.current(http), connection);
        return ResponseEntity.ok(new CommonView(200, "Extension disconnected"));
    }

    // ── owner only (checked by AuthInterceptor) ──

    @Operation(summary = "All accounts (owner)")
    @Access(Rule.OWNER)
    @GetMapping(value = "/users", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> users() {
        return ResponseEntity.ok(new CommonView(200, "OK", auth.listUsers()));
    }

    @Operation(summary = "Create an account (owner)", description = "Blank password = a temporary one is generated and returned once.")
    @Access(Rule.OWNER)
    @PostMapping(value = "/users", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> create(@RequestBody UserRequest req, HttpServletRequest http) {
        AuthUser owner = AuthInterceptor.current(http);
        return ResponseEntity.ok(new CommonView(200, "Account created",
                auth.createUser(owner, req.name(), req.email(), req.role(), req.password(), req.contactNumber())));
    }

    @Operation(summary = "Update an account (owner)", description = "active=false switches it off and signs it out everywhere.")
    @Access(Rule.OWNER)
    @PutMapping(value = "/users/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> update(@PathVariable String id, @RequestBody UserRequest req, HttpServletRequest http) {
        AuthUser owner = AuthInterceptor.current(http);
        return ResponseEntity.ok(new CommonView(200, "Account saved",
                auth.updateUser(owner, id, req.name(), req.email(), req.role(), req.active(), req.contactNumber())));
    }

    @Operation(summary = "Reset a password (owner)", description = "Returns a new temporary password once and signs the account out everywhere.")
    @Access(Rule.OWNER)
    @PostMapping(value = "/users/{id}/reset-password", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> reset(@PathVariable String id, HttpServletRequest http) {
        AuthUser owner = AuthInterceptor.current(http);
        return ResponseEntity.ok(new CommonView(200, "New temporary password made", auth.resetPassword(owner, id)));
    }

    @Operation(summary = "Sign an account out everywhere (owner)")
    @Access(Rule.OWNER)
    @PostMapping(value = "/users/{id}/sign-out", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonView> signOut(@PathVariable String id) {
        auth.signOutEverywhere(id);
        return ResponseEntity.ok(new CommonView(200, "Signed out everywhere"));
    }

    private static String firstName(String name) {
        if (name == null || name.isBlank()) {
            return "there";
        }
        return name.trim().split("\\s+")[0];
    }
}
