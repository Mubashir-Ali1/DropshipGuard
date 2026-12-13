package org.example.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.example.Service.auth.AuthService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Util.URIs;
import org.example.common.AuthException;
import org.example.entity.Client;
import org.example.repository.ClientRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

/**
 * Every API call needs a signed-in user (header "Authorization: Bearer &lt;token&gt;"), except signing in and the
 * AliExpress OAuth callback / public status.
 *
 * <ul>
 *   <li>Owner-only: account management (/auth/users, /user) and /admin.</li>
 *   <li>A VA only reaches their own data: a {@code userId} parameter must be their own id and a {@code clientId}
 *       parameter must be one of their clients.</li>
 *   <li>Someone who still has a temporary password can only pick a new one (and sign out).</li>
 * </ul>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String ATTR = "authUser";
    private static final String BASE = "/" + URIs.BASE;
    private static final Set<String> PUBLIC = Set.of(
            BASE + "/auth/login",
            BASE + "/aliexpress/oauth/callback",
            BASE + "/aliexpress/status");

    private final AuthService auth;
    private final ClientRepository clients;

    public AuthInterceptor(AuthService auth, ClientRepository clients) {
        this.auth = auth;
        this.clients = clients;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = path(request);
        if (PUBLIC.contains(path)) {
            return true;
        }
        AuthUser user = auth.authenticate(bearer(request));
        request.setAttribute(ATTR, user);

        if (user.mustChangePassword() && !path.startsWith(BASE + "/auth/")) {
            throw AuthException.forbidden("Choose your own password first.");
        }
        if (!user.owner()) {
            if (path.startsWith(BASE + "/auth/users") || path.startsWith(BASE + "/user/") || path.startsWith(BASE + "/admin/")) {
                throw AuthException.forbidden("Only the owner can do this.");
            }
            String userId = request.getParameter("userId");
            if (userId != null && !userId.isBlank() && !userId.trim().equals(user.id())) {
                throw AuthException.forbidden("You can only see your own clients.");
            }
            String clientId = request.getParameter("clientId");
            if (clientId != null && !clientId.isBlank()) {
                Client c = clients.findById(clientId.trim()).orElse(null);
                // An unknown client is left to the endpoint (it answers "not found").
                if (c != null && c.getUserId() != null && !c.getUserId().equals(user.id())) {
                    throw AuthException.forbidden("This client belongs to someone else.");
                }
            }
        }
        return true;
    }

    public static String bearer(HttpServletRequest request) {
        String h = request.getHeader("Authorization");
        if (h == null) {
            return null;
        }
        h = h.trim();
        return h.regionMatches(true, 0, "Bearer ", 0, 7) ? h.substring(7).trim() : null;
    }

    /** The caller, as set by {@link #preHandle}. */
    public static AuthUser current(HttpServletRequest request) {
        Object u = request.getAttribute(ATTR);
        if (u instanceof AuthUser a) {
            return a;
        }
        throw AuthException.unauthorized("Please sign in.");
    }

    /** The caller of the API call being handled on this thread, or null (start-up jobs, schedulers, tests). */
    public static String currentUserIdOrNull() {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        if (a instanceof ServletRequestAttributes s && s.getRequest().getAttribute(ATTR) instanceof AuthUser u) {
            return u.id();
        }
        return null;
    }

    private static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && uri.startsWith(ctx)) {
            uri = uri.substring(ctx.length());
        }
        while (uri.length() > 1 && uri.endsWith("/")) {
            uri = uri.substring(0, uri.length() - 1);
        }
        return uri;
    }
}
