package org.example.config.access;

import org.example.config.AuthInterceptor;
import org.example.config.access.Access.Kind;
import org.example.config.access.Access.Rule;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every endpoint says who may call it, only the expected few are public, and every id it takes is one the access
 * check knows how to trace back to a client. A new endpoint that skips any of this fails here.
 */
class AccessCoverageTest {

    private static final Set<String> EXPECTED_PUBLIC = Set.of(
            "AuthController.login",
            "AliExpressController.publicStatus",
            "AliExpressController.callback");

    private static List<Method> endpoints() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Method> out = new ArrayList<>();
        for (BeanDefinition d : scan.findCandidateComponents("org.example")) {
            Class<?> type = Class.forName(d.getBeanClassName());
            if (type.getName().contains("Test")) {
                continue; // controllers made up inside tests
            }
            for (Method m : type.getDeclaredMethods()) {
                if (AnnotatedElementUtils.hasAnnotation(m, RequestMapping.class)) {
                    out.add(m);
                }
            }
        }
        return out;
    }

    private static Access accessOf(Method m) {
        Access a = AnnotatedElementUtils.findMergedAnnotation(m, Access.class);
        return a != null ? a : AnnotatedElementUtils.findMergedAnnotation(m.getDeclaringClass(), Access.class);
    }

    private static String name(Method m) {
        return m.getDeclaringClass().getSimpleName() + "." + m.getName();
    }

    @Test
    void scanFindsTheControllers() throws Exception {
        assertTrue(endpoints().size() > 80, "found only " + endpoints().size() + " endpoints");
    }

    @Test
    void everyEndpointHasAnAccessRule() throws Exception {
        Set<String> missing = new TreeSet<>();
        for (Method m : endpoints()) {
            if (accessOf(m) == null) {
                missing.add(name(m));
            }
        }
        assertTrue(missing.isEmpty(), "Endpoints without @Access: " + missing);
    }

    @Test
    void onlyTheExpectedEndpointsArePublic() throws Exception {
        Set<String> open = new TreeSet<>();
        for (Method m : endpoints()) {
            Access a = accessOf(m);
            if (a != null && a.value() == Rule.PUBLIC) {
                open.add(name(m));
            }
        }
        assertEquals(new TreeSet<>(EXPECTED_PUBLIC), open);
    }

    @Test
    void everyIdParameterIsTraceableToAClient() throws Exception {
        Set<String> bad = new TreeSet<>();
        for (Method m : endpoints()) {
            Access a = accessOf(m);
            if (a == null || a.value() != Rule.USER) {
                continue;
            }
            for (Parameter p : m.getParameters()) {
                String n = paramName(p);
                if (n == null || !(n.equals("id") || n.endsWith("Id"))) {
                    continue;
                }
                boolean known = AccessService.PARAMS.containsKey(n) || n.equals("userId")
                        || (n.equals("id") && a.id() != Kind.NONE);
                if (!known) {
                    bad.add(name(m) + "(" + n + ")");
                }
            }
        }
        assertTrue(bad.isEmpty(), "Ids the access check can't trace to a client: " + bad);
    }

    @Test
    void anIdKindIsOnlyDeclaredWhereThereIsAnId() throws Exception {
        Set<String> bad = new TreeSet<>();
        for (Method m : endpoints()) {
            Access own = AnnotatedElementUtils.findMergedAnnotation(m, Access.class);
            if (own == null || own.id() == Kind.NONE) {
                continue;
            }
            boolean hasId = false;
            for (Parameter p : m.getParameters()) {
                hasId |= "id".equals(paramName(p));
            }
            if (!hasId) {
                bad.add(name(m));
            }
        }
        assertTrue(bad.isEmpty(), "@Access(id = …) on endpoints without an id: " + bad);
    }

    private static Needs needsOf(Method m) {
        Needs n = AnnotatedElementUtils.findMergedAnnotation(m, Needs.class);
        return n != null ? n : AnnotatedElementUtils.findMergedAnnotation(m.getDeclaringClass(), Needs.class);
    }

    /** A team member may call a USER endpoint only when their role allows it: each one says what it needs. */
    @Test
    void everyUserEndpointSaysWhatATeamMemberNeeds() throws Exception {
        Set<String> missing = new TreeSet<>();
        for (Method m : endpoints()) {
            Access a = accessOf(m);
            Needs n = needsOf(m);
            if (a != null && a.value() == Rule.USER && (n == null || n.value().length == 0)) {
                missing.add(name(m));
            }
        }
        assertTrue(missing.isEmpty(), "USER endpoints without @Needs: " + missing);
    }

    /** Any team member may change only their own things (settings, drafts, password): other changes need a permission. */
    @Test
    void changesNeedARealPermission() throws Exception {
        Set<String> own = Set.of("AddOrderWorkController", "AuthController", "PreferencesController.update");
        Set<String> loose = new TreeSet<>();
        for (Method m : endpoints()) {
            Access a = accessOf(m);
            Needs n = needsOf(m);
            boolean change = !AnnotatedElementUtils.hasAnnotation(m, org.springframework.web.bind.annotation.GetMapping.class);
            if (a == null || a.value() != Rule.USER || n == null || !change
                    || own.contains(m.getDeclaringClass().getSimpleName()) || own.contains(name(m))) {
                continue;
            }
            if (java.util.Arrays.asList(n.value()).contains(Perm.ANYONE)) {
                loose.add(name(m));
            }
        }
        assertTrue(loose.isEmpty(), "Changes any team member could make: " + loose);
    }

    @Test
    void theInterceptorReadsTheSameNeedsAsThisTest() throws Exception {
        for (Method m : endpoints()) {
            Object bean = org.mockito.Mockito.mock(m.getDeclaringClass());
            assertEquals(needsOf(m), AuthInterceptor.needsOf(new HandlerMethod(bean, m)), name(m));
        }
    }

    @Test
    void theInterceptorReadsTheSameRuleAsThisTest() throws Exception {
        for (Method m : endpoints()) {
            Object bean = org.mockito.Mockito.mock(m.getDeclaringClass());
            assertEquals(accessOf(m), AuthInterceptor.accessOf(new HandlerMethod(bean, m)), name(m));
        }
    }

    private static String paramName(Parameter p) {
        RequestParam rp = p.getAnnotation(RequestParam.class);
        PathVariable pv = p.getAnnotation(PathVariable.class);
        if (rp == null && pv == null) {
            return null;
        }
        String n = rp != null ? (rp.name().isEmpty() ? rp.value() : rp.name()) : (pv.name().isEmpty() ? pv.value() : pv.name());
        if (n.isEmpty()) {
            assertFalse(p.getName().matches("arg\\d+"), "compile with -parameters: " + p);
            n = p.getName();
        }
        return n;
    }
}
