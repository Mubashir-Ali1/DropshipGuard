package org.example.config.access;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.SerializationConfig;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.BeanPropertyWriter;
import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.config.AuthInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Hides the fields marked {@link OnlyWith} from team members whose role doesn't include the permission: they go out
 * as {@code null} (lists as {@code []}). This runs on every JSON answer, so a number can't slip out through a page
 * that forgot to hide it. Spring Boot adds this module to its JSON mapper.
 */
@Component
public class HiddenFieldsModule extends SimpleModule {

    public HiddenFieldsModule() {
        super("HiddenFields");
        setSerializerModifier(new BeanSerializerModifier() {
            @Override
            public List<BeanPropertyWriter> changeProperties(SerializationConfig config, BeanDescription desc,
                                                             List<BeanPropertyWriter> props) {
                List<BeanPropertyWriter> out = new ArrayList<>(props.size());
                for (BeanPropertyWriter w : props) {
                    OnlyWith only = w.getAnnotation(OnlyWith.class);
                    out.add(only == null ? w : new Hiding(w, only.value()));
                }
                return out;
            }
        });
    }

    /** The caller of the API call on this thread, or null (no request: start-up jobs, schedulers, tests). */
    public static AuthUser caller() {
        RequestAttributes a = RequestContextHolder.getRequestAttributes();
        if (a instanceof ServletRequestAttributes s && s.getRequest().getAttribute(AuthInterceptor.ATTR) instanceof AuthUser u) {
            return u;
        }
        return null;
    }

    /** True when the caller is a team member whose role lacks one of these permissions. */
    public static boolean hidden(AuthUser user, Perm... needed) {
        if (user == null || !user.member()) {
            return false;
        }
        for (Perm p : needed) {
            if (!user.can(p)) {
                return true;
            }
        }
        return false;
    }

    /** {@link #hidden(AuthUser, Perm...)} for the caller of this request. */
    public static boolean hiddenFromCaller(Perm... needed) {
        return hidden(caller(), needed);
    }

    static final class Hiding extends BeanPropertyWriter {
        private final Perm[] needed;

        Hiding(BeanPropertyWriter base, Perm[] needed) {
            super(base);
            this.needed = needed;
        }

        @Override
        public void serializeAsField(Object bean, JsonGenerator gen, SerializerProvider prov) throws Exception {
            if (!hiddenFromCaller(needed)) {
                super.serializeAsField(bean, gen, prov);
                return;
            }
            gen.writeFieldName(getName());
            Class<?> type = getType().getRawClass();
            if (Collection.class.isAssignableFrom(type) || type.isArray()) {
                gen.writeStartArray();
                gen.writeEndArray();
            } else {
                gen.writeNull();
            }
        }

        @Override
        public void serializeAsElement(Object bean, JsonGenerator gen, SerializerProvider prov) throws Exception {
            if (hiddenFromCaller(needed)) {
                gen.writeNull();
            } else {
                super.serializeAsElement(bean, gen, prov);
            }
        }
    }
}
