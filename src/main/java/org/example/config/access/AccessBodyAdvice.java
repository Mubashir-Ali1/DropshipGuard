package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.bean.requests.AddBatchReqParam;
import org.example.bean.requests.AddOrderReqParam;
import org.example.config.AuthInterceptor;
import org.example.config.access.Access.Kind;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The body half of the access check: a request body with a {@code clientId} (any request type, record or bean) must
 * name one of the caller's clients, and a stock item in the body (new stock batch, stock order) one of their items.
 * The query / path half is in {@link AuthInterceptor}.
 */
@ControllerAdvice
public class AccessBodyAdvice extends RequestBodyAdviceAdapter {

    private static final Map<Class<?>, Optional<Method>> CLIENT_ID = new ConcurrentHashMap<>();

    private final AccessService access;

    public AccessBodyAdvice(AccessService access) {
        this.access = access;
    }

    @Override
    public boolean supports(MethodParameter methodParameter, Type targetType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object afterBodyRead(Object body, HttpInputMessage inputMessage, MethodParameter parameter, Type targetType,
                                Class<? extends HttpMessageConverter<?>> converterType) {
        AuthUser user = caller();
        if (user == null || user.owner() || body == null) {
            return body;
        }
        access.check(user, Kind.CLIENT, clientIdOf(body));
        if (body instanceof AddBatchReqParam b) {
            access.check(user, Kind.ITEM, b.getItemId());
        } else if (body instanceof AddOrderReqParam o) {
            access.check(user, Kind.ITEM, o.getItemId());
        }
        return body;
    }

    private static AuthUser caller() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes s
                && s.getRequest().getAttribute(AuthInterceptor.ATTR) instanceof AuthUser u) {
            return u;
        }
        return null;
    }

    /** The body's {@code clientId} (record component or getter), or null. */
    static String clientIdOf(Object body) {
        Optional<Method> m = CLIENT_ID.computeIfAbsent(body.getClass(), AccessBodyAdvice::clientIdAccessor);
        if (m.isEmpty()) {
            return null;
        }
        try {
            Object v = m.get().invoke(body);
            return v instanceof String s ? s : null;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read clientId of " + body.getClass().getName(), e);
        }
    }

    private static Optional<Method> clientIdAccessor(Class<?> type) {
        if (type.isRecord()) {
            for (RecordComponent c : type.getRecordComponents()) {
                if (c.getName().equals("clientId") && c.getType() == String.class) {
                    return Optional.of(accessible(c.getAccessor()));
                }
            }
            return Optional.empty();
        }
        try {
            Method g = type.getMethod("getClientId");
            return g.getReturnType() == String.class && g.getParameterCount() == 0 ? Optional.of(accessible(g)) : Optional.empty();
        } catch (NoSuchMethodException e) {
            return Optional.empty();
        }
    }

    private static Method accessible(Method m) {
        m.setAccessible(true);
        return m;
    }
}
