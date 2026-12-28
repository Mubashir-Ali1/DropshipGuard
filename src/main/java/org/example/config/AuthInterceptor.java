package org.example.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.example.Service.auth.AuthService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Util.URIs;
import org.example.common.AuthException;
import org.example.config.access.Access;
import org.example.config.access.Access.Kind;
import org.example.config.access.Access.Rule;
import org.example.config.access.AccessService;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;

/**
 * Every API call needs a signed-in user (header "Authorization: Bearer &lt;token&gt;"), unless its endpoint is
 * marked {@code @Access(PUBLIC)} (signing in, the AliExpress OAuth callback / public status).
 *
 * <ul>
 *   <li>Each endpoint says who may call it with {@link Access}; an endpoint without it is refused.</li>
 *   <li>Owner-only: {@code @Access(OWNER)}, plus everything under /auth/users, /user and /admin.</li>
 *   <li>Anyone else only reaches their own data: a {@code userId} parameter must be their own id, and every client
 *       reference ({@code clientId}, or the id of an order, item, stock batch, alert, purchase, tracker or product,
 *       in the query or the path) must point to one of their clients. Client references in the request body are
 *       checked by {@link org.example.config.access.AccessBodyAdvice}.</li>
 *   <li>A team member also needs their role to allow the call: the endpoint names the permissions it needs with
 *       {@link Needs} (any one of them). VAs and the owner can do everything in their own business.</li>
 *   <li>Someone who still has a temporary password can only pick a new one (and sign out).</li>
 * </ul>
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);

    public static final String ATTR = "authUser";
    private static final String BASE = "/" + URIs.BASE;

    private final AuthService auth;
    private final AccessService access;

    public AuthInterceptor(AuthService auth, AccessService access) {
        this.auth = auth;
        this.access = access;
    }

    /** The {@link Access} of an endpoint (method first, then its class), or null. */
    public static Access accessOf(HandlerMethod hm) {
        Access a = AnnotatedElementUtils.findMergedAnnotation(hm.getMethod(), Access.class);
        return a != null ? a : AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Access.class);
    }

    /** The {@link Needs} of an endpoint (method first, then its class), or null. */
    public static Needs needsOf(HandlerMethod hm) {
        Needs n = AnnotatedElementUtils.findMergedAnnotation(hm.getMethod(), Needs.class);
        return n != null ? n : AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), Needs.class);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        Access rule = handler instanceof HandlerMethod hm ? accessOf(hm) : null;
        if (rule != null && rule.value() == Rule.PUBLIC) {
            return true;
        }
        String path = path(request);
        AuthService.Caller caller = auth.authenticateCaller(bearer(request));
        AuthUser user = caller.user();
        request.setAttribute(ATTR, user);
        if (caller.extension() && !extensionMayCall(path)) {
            // An extension token only saves orders: everything else needs the app.
            throw AuthException.forbidden("The extension can't do this. Open SellerCluster to do it.");
        }

        if (user.mustChangePassword() && !path.startsWith(BASE + "/auth/")) {
            throw AuthException.forbidden("Choose your own password first.");
        }
        if (handler instanceof HandlerMethod hm && rule == null) {
            // Fail closed: a new endpoint nobody marked is not reachable (AccessCoverageTest catches it first).
            log.error("Endpoint without @Access refused: {} {}", request.getMethod(), hm.getShortLogMessage());
            throw AuthException.forbidden("This is not available.");
        }
        boolean ownerOnly = (rule != null && rule.value() == Rule.OWNER)
                || path.startsWith(BASE + "/auth/users") || path.startsWith(BASE + "/user/") || path.startsWith(BASE + "/admin/");
        if (ownerOnly && !user.owner()) {
            throw AuthException.forbidden("Only the owner can do this.");
        }
        if (rule != null && rule.value() == Rule.MANAGER && user.member()) {
            throw AuthException.forbidden("Only your VA can do this.");
        }
        if (user.member() && handler instanceof HandlerMethod hm && rule.value() == Rule.USER) {
            checkRole(user, hm);
        }
        if (!user.owner()) {
            String userId = request.getParameter("userId");
            if (userId != null && !userId.isBlank() && !userId.trim().equals(user.id())) {
                throw AuthException.forbidden("You can only see your own clients.");
            }
            for (Map.Entry<String, Kind> p : AccessService.PARAMS.entrySet()) {
                access.check(user, p.getValue(), request.getParameter(p.getKey()));
                access.check(user, p.getValue(), pathVariable(request, p.getKey()));
            }
            if (rule != null && rule.id() != Kind.NONE) {
                access.check(user, rule.id(), request.getParameter("id"));
                access.check(user, rule.id(), pathVariable(request, "id"));
            }
        }
        return true;
    }

    /** What an extension token may reach: the capture calls, who it is signed in as, and signing itself out. */
    static boolean extensionMayCall(String path) {
        return path.startsWith(BASE + "/capture/") || path.equals(BASE + "/auth/me") || path.equals(BASE + "/auth/logout");
    }

    /** A team member's role must allow the call (any one of the permissions the endpoint needs). */
    private static void checkRole(AuthUser user, HandlerMethod hm) {
        Needs needs = needsOf(hm);
        if (needs == null || needs.value().length == 0) {
            // Fail closed, like a missing @Access (AccessCoverageTest catches it first).
            log.error("Endpoint without @Needs refused for a team member: {}", hm.getShortLogMessage());
            throw AuthException.forbidden("This is not available.");
        }
        for (Perm p : needs.value()) {
            if (user.can(p)) {
                return;
            }
        }
        throw AuthException.forbidden(refusal(needs.value()));
    }

    /** "Your role doesn't include “Dropshipping › Delete orders”. Ask your VA if you need it." */
    static String refusal(Perm[] needed) {
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < needed.length; i++) {
            names.append(i == 0 ? "" : i == needed.length - 1 ? " or " : ", ").append("“").append(needed[i].fullLabel()).append("”");
        }
        return "Your role doesn't include " + names + ". Ask your VA if you need it.";
    }

    @SuppressWarnings("unchecked")
    private static String pathVariable(HttpServletRequest request, String name) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        return vars instanceof Map<?, ?> m ? (String) ((Map<String, String>) m).get(name) : null;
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
