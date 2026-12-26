package org.example.Service.impl;

import org.example.Service.auth.AuthService.AuthUser;
import org.example.bean.requests.AddClientReqParam;
import org.example.config.AuthInterceptor;
import org.example.config.access.Perm;
import org.example.entity.Client;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A member's client form comes back without what their role hides: saving it must not clear those. */
class ClientKeepHiddenTest {

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void signedIn(AuthUser user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(AuthInterceptor.ATTR, user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private static Client saved() {
        Client c = new Client();
        c.setClientEmail("bob@shop.test");
        c.setClientPhone("0123");
        c.setClientProfitShare(40);
        return c;
    }

    private static AddClientReqParam form() {
        AddClientReqParam r = new AddClientReqParam();
        r.setClientName("Bob");
        r.setClientEmail(null);
        r.setClientPhone(null);
        r.setClientProfitShare(0);
        return r;
    }

    @Test
    void hiddenContactAndShareStayAsSaved() {
        signedIn(new AuthUser("m", "M", "m@x", "MEMBER", false, false, "va", EnumSet.of(Perm.DROP_VIEW, Perm.CLIENT_SETTINGS)));
        AddClientReqParam r = form();
        ClientServiceImpl.keepHidden(saved(), r);
        assertEquals("bob@shop.test", r.getClientEmail());
        assertEquals("0123", r.getClientPhone());
        assertEquals(40, r.getClientProfitShare());
    }

    @Test
    void whatTheyMaySeeTheyMayChange() {
        signedIn(new AuthUser("m", "M", "m@x", "MEMBER", false, false, "va",
                EnumSet.of(Perm.DROP_VIEW, Perm.CLIENT_SETTINGS, Perm.CLIENT_CONTACT, Perm.SEE_AGREEMENT, Perm.SEE_PROFIT)));
        AddClientReqParam r = form();
        r.setClientEmail("new@shop.test");
        r.setClientProfitShare(55);
        ClientServiceImpl.keepHidden(saved(), r);
        assertEquals("new@shop.test", r.getClientEmail());
        assertEquals(55, r.getClientProfitShare());

        signedIn(new AuthUser("va", "VA", "v@x", "VA", false, false));
        r = form();
        r.setClientProfitShare(70);
        ClientServiceImpl.keepHidden(saved(), r);
        assertEquals(70, r.getClientProfitShare());
    }
}
