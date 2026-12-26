package org.example.config.access;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.common.BusinessException;
import org.example.config.AuthInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The optional role limits: edit lock after N days and "only their own orders". */
class OrderLimitsTest {

    private static final ZoneId Z = ZoneId.of("Europe/London");

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void member(OrderLimits limits) {
        signedIn(new AuthUser("m1", "Sara", "s@x", "MEMBER", false, false, "va", EnumSet.allOf(Perm.class), Set.of(), limits));
    }

    private static void signedIn(AuthUser user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("zone", Z.getId());
        request.setAttribute(AuthInterceptor.ATTR, user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static LocalDate today() {
        return LocalDate.now(Z);
    }

    @Test
    void noLimitsByDefault() {
        member(OrderLimits.NONE);
        assertDoesNotThrow(() -> OrderLimits.check("someone-else", today().minusYears(2), "change"));
    }

    @Test
    void lockRefusesOlderOrders() {
        member(new OrderLimits(7, false));
        assertDoesNotThrow(() -> OrderLimits.check("m1", today().minusDays(7), "change"));
        BusinessException e = assertThrows(BusinessException.class, () -> OrderLimits.check("m1", today().minusDays(8), "change"));
        assertEquals(403, e.getCode());
        assertTrue(e.getMessage().contains("older than 7 days"), e.getMessage());
        assertThrows(BusinessException.class, () -> OrderLimits.check(null, today().minusDays(30), "add"));
        assertDoesNotThrow(() -> OrderLimits.check("m1", null, "change"));
    }

    @Test
    void ownOrdersOnly() {
        member(new OrderLimits(null, true));
        assertDoesNotThrow(() -> OrderLimits.check("m1", today().minusYears(1), "delete"));
        assertThrows(BusinessException.class, () -> OrderLimits.check("other", today(), "delete"));
        assertThrows(BusinessException.class, () -> OrderLimits.check(null, today(), "change"));
        assertDoesNotThrow(() -> OrderLimits.check(null, today(), "add"));
    }

    @Test
    void theVaIsNeverLimited() {
        signedIn(new AuthUser("va", "Vic", "v@x", "VA", false, false, "va", null, null, new OrderLimits(1, true)));
        assertDoesNotThrow(() -> OrderLimits.check("other", today().minusYears(3), "delete"));
        RequestContextHolder.resetRequestAttributes();
        assertDoesNotThrow(() -> OrderLimits.check("other", today().minusYears(3), "delete"));
    }
}
