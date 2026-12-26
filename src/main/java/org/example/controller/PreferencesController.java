package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.preferences.PreferencesService;
import org.example.Util.URIs;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * The signed-in user's display choices (/me/preferences — always the caller's own, there is no user parameter) and
 * the notes printed on a client's reports (/report-notes — clientId is checked by {@link AuthInterceptor}).
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(value = URIs.BASE, produces = MediaType.APPLICATION_JSON_VALUE)
@Access
public class PreferencesController {

    private final PreferencesService service;

    public PreferencesController(PreferencesService service) {
        this.service = service;
    }

    public record NoteRequest(String note) {
    }

    @Operation(summary = "My display choices (theme, periods, selected client, export columns…)")
    @Needs(Perm.ANYONE)
    @GetMapping("/me/preferences")
    public CommonView get(HttpServletRequest request) {
        return new CommonView(200, "Preferences", service.get(AuthInterceptor.current(request).id()));
    }

    @Operation(summary = "Save some of my display choices (null or empty removes one); answers with all of them")
    @Needs(Perm.ANYONE)
    @PatchMapping(value = "/me/preferences", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView update(@RequestBody(required = false) Map<String, String> changes, HttpServletRequest request) {
        return new CommonView(200, "Preferences saved", service.update(AuthInterceptor.current(request).id(), changes));
    }

    @Operation(summary = "The note printed on a client's report (kind = client or orders)")
    @Needs(Perm.REPORTS)
    @GetMapping("/report-notes")
    public CommonView getNote(@RequestParam(required = false) String clientId, @RequestParam(required = false) String kind) {
        return new CommonView(200, "Report note", service.getNote(clientId, kind));
    }

    @Operation(summary = "Save the note printed on a client's report (empty removes it)")
    @Needs(Perm.REPORTS)
    @PutMapping(value = "/report-notes", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonView saveNote(@RequestParam(required = false) String clientId, @RequestParam(required = false) String kind,
                               @RequestBody(required = false) NoteRequest in, HttpServletRequest request) {
        return new CommonView(200, "Note saved", service.saveNote(clientId, kind, in == null ? null : in.note(), AuthInterceptor.current(request).id()));
    }
}
