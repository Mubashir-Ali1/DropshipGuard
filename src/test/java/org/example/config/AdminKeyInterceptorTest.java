package org.example.config;

import org.example.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class AdminKeyInterceptorTest {

    private static final String KEY = "a-very-long-admin-key-123";

    private static MockHttpServletRequest req(String key, String ip) {
        MockHttpServletRequest r = new MockHttpServletRequest("GET", "/ecom/api/v1/admin/aliexpress/status");
        if (key != null) {
            r.addHeader(AdminKeyInterceptor.HEADER, key);
        }
        r.addHeader("X-Real-IP", ip);
        return r;
    }

    private static int code(AdminKeyInterceptor i, MockHttpServletRequest r) {
        BusinessException e = assertThrows(BusinessException.class, () -> i.preHandle(r, new MockHttpServletResponse(), null));
        return e.getCode();
    }

    @Test
    void switchedOffWithoutAKey() {
        assertEquals(503, code(new AdminKeyInterceptor(""), req(KEY, "1.1.1.1")));
        assertEquals(503, code(new AdminKeyInterceptor("short"), req("short", "1.1.1.1")));
    }

    @Test
    void missingOrWrongKeyIsRefused() {
        AdminKeyInterceptor i = new AdminKeyInterceptor(KEY);
        assertEquals(401, code(i, req(null, "2.2.2.2")));
        assertEquals(401, code(i, req("wrong-key-but-long-enough", "2.2.2.2")));
    }

    @Test
    void rightKeyPasses() {
        AdminKeyInterceptor i = new AdminKeyInterceptor(KEY);
        assertTrue(i.preHandle(req(KEY, "3.3.3.3"), new MockHttpServletResponse(), null));
        assertTrue(i.preHandle(req("  " + KEY + " ", "3.3.3.3"), new MockHttpServletResponse(), null));
    }

    @Test
    void preflightNeedsNoKey() {
        MockHttpServletRequest r = new MockHttpServletRequest("OPTIONS", "/ecom/api/v1/admin/aliexpress/status");
        assertTrue(new AdminKeyInterceptor(KEY).preHandle(r, new MockHttpServletResponse(), null));
    }

    @Test
    void tooManyWrongKeysBlocksTheAddressOnly() {
        AdminKeyInterceptor i = new AdminKeyInterceptor(KEY);
        for (int n = 0; n < 10; n++) {
            assertEquals(401, code(i, req("wrong-key-but-long-enough", "4.4.4.4")));
        }
        assertEquals(429, code(i, req(KEY, "4.4.4.4")));
        assertTrue(i.preHandle(req(KEY, "5.5.5.5"), new MockHttpServletResponse(), null));
    }
}
