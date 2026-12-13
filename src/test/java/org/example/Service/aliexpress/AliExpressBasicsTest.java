package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.common.BusinessException;
import org.example.config.AliExpressProperties;
import org.example.entity.ServiceToken;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.example.Service.aliexpress.AliExpressException.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Country codes, base URLs, error sorting and token answers. */
class AliExpressBasicsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ── ship-to country ──
    @Test
    void countriesAreNormalised() {
        assertEquals("US", ShipToCountry.normalize(null, "US"));
        assertEquals("US", ShipToCountry.normalize("  ", "US"));
        assertEquals("US", ShipToCountry.normalize("—", "US"));
        assertEquals("US", ShipToCountry.normalize("us", "UK"));
        assertEquals("UK", ShipToCountry.normalize("GB", "US"));
        assertEquals("UK", ShipToCountry.normalize("uk", "US"));
        assertEquals("CA", ShipToCountry.normalize(" ca ", "US"));
        BusinessException e = assertThrows(BusinessException.class, () -> ShipToCountry.normalize("ZZ", "US"));
        assertTrue(e.getMessage().contains("isn't supported"));
    }

    @Test
    void clientCountryNamesAreUnderstood() {
        assertEquals("UK", ShipToCountry.resolve("United Kingdom", "US").code());
        assertEquals("UK", ShipToCountry.resolve("GBR", "US").code());
        assertEquals("US", ShipToCountry.resolve("United States", "UK").code());
        assertEquals("PK", ShipToCountry.resolve("pakistan", "US").code());
        assertEquals("DE", ShipToCountry.resolve("Germany", "US").code());
        assertEquals("AU", ShipToCountry.resolve(" AU ", "US").code());
        assertNull(ShipToCountry.resolve("Germany", "US").note());
        assertNull(ShipToCountry.resolve(null, "US").note());
        // unknown or unsupported: the default, with a note instead of an error
        ShipToCountry.Resolved r = ShipToCountry.resolve("Atlantis", "US");
        assertEquals("US", r.code());
        assertTrue(r.note().contains("Atlantis"));
        assertEquals("US", ShipToCountry.resolve("Antarctica", "US").code());
    }

    // ── target currency ──
    @Test
    void currenciesResolveWithFallback() {
        assertEquals("GBP", TargetCurrency.resolve(" gbp ", "USD").code());
        assertEquals("EUR", TargetCurrency.resolve("EUR", "USD").code());
        assertNull(TargetCurrency.resolve("AUD", "USD").note());
        assertEquals("USD", TargetCurrency.resolve(null, "USD").code());
        assertNull(TargetCurrency.resolve("", "USD").note());
        TargetCurrency.Resolved pkr = TargetCurrency.resolve("PKR", "USD");
        assertEquals("USD", pkr.code());
        assertTrue(pkr.note().contains("PKR"));
        TargetCurrency.Resolved bad = TargetCurrency.resolve("dollars", "USD");
        assertEquals("USD", bad.code());
        assertTrue(bad.note().contains("isn't a currency code"));
    }

    // ── base URLs ──
    @Test
    void baseUrlsAreHostOnly() {
        assertEquals("https://api-sg.aliexpress.com", AliExpressProperties.normalizeBaseUrl(null));
        assertEquals("https://api-sg.aliexpress.com", AliExpressProperties.normalizeBaseUrl(" "));
        assertEquals("https://api-pre.aliexpress.com", AliExpressProperties.normalizeBaseUrl("https://api-pre.aliexpress.com/sync"));
        assertEquals("https://api-pre.aliexpress.com", AliExpressProperties.normalizeBaseUrl("https://api-pre.aliexpress.com/sync/"));
        assertEquals("https://api-sg.aliexpress.com", AliExpressProperties.normalizeBaseUrl("https://api-sg.aliexpress.com/rest"));
        assertEquals("https://api-sg.aliexpress.com", AliExpressProperties.normalizeBaseUrl("api-sg.aliexpress.com/"));
    }

    @Test
    void configuredNeedsBothKeyAndSecret() {
        AliExpressProperties p = new AliExpressProperties();
        assertFalse(p.isConfigured());
        p.getApp().setKey("123");
        assertFalse(p.isConfigured());
        p.getApp().setSecret(" ");
        assertFalse(p.isConfigured());
        p.getApp().setSecret("abc");
        assertTrue(p.isConfigured());
    }

    // ── errors ──
    @Test
    void errorsAreSorted() {
        assertNull(AliExpressErrors.classify(null, null));
        assertNull(AliExpressErrors.classify("0", "Call succeeds"));
        assertEquals(RATE_LIMITED, AliExpressErrors.classify("ApiCallLimit", "Api access frequency exceeds the limit. this ban will last 1 seconds"));
        assertEquals(RATE_LIMITED, AliExpressErrors.classify("X", "frequency exceeds the limit"));
        assertEquals(TOKEN_INVALID, AliExpressErrors.classify("IllegalAccessToken", "The specified access token is invalid or expired"));
        assertEquals(TOKEN_INVALID, AliExpressErrors.classify("IllegalRefreshToken", null));
        assertEquals(PERMISSION, AliExpressErrors.classify("InsufficientPermission", "Insufficient isv permissions"));
        assertEquals(PERMISSION, AliExpressErrors.classify("IncompleteSignature", "The request signature does not conform"));
        assertEquals(API_ERROR, AliExpressErrors.classify("15", "Remote service error"));
    }

    @Test
    void errorCodesAreFoundInBodies() throws Exception {
        var flat = MAPPER.readTree("{\"code\":\"ApiCallLimit\",\"message\":\"frequency exceeds\"}");
        assertEquals("ApiCallLimit", AliExpressErrors.code(flat));
        assertEquals("frequency exceeds", AliExpressErrors.message(flat));
        var wrapped = MAPPER.readTree("{\"error_response\":{\"code\":\"IllegalAccessToken\",\"msg\":\"bad token\"}}");
        assertEquals("IllegalAccessToken", AliExpressErrors.code(wrapped));
        assertEquals("bad token", AliExpressErrors.message(wrapped));
        var ok = MAPPER.readTree("{\"code\":\"0\",\"rsp_code\":200}");
        assertNull(AliExpressErrors.classify(AliExpressErrors.code(ok), AliExpressErrors.message(ok)));
    }

    @Test
    void everyKindHasAFriendlyMessage() {
        for (AliExpressException.Kind k : AliExpressException.Kind.values()) {
            assertFalse(AliExpressErrors.friendly(k).isBlank(), k.name());
        }
    }

    // ── tokens ──
    @Test
    void tokenWithAbsoluteExpiries() throws Exception {
        long access = Instant.parse("2026-12-20T10:00:00Z").toEpochMilli();
        long refresh = Instant.parse("2027-01-19T10:00:00Z").toEpochMilli();
        var body = MAPPER.readTree("{\"access_token\":\"AT\",\"refresh_token\":\"RT\",\"expire_time\":" + access
                + ",\"refresh_token_valid_time\":" + refresh + ",\"account\":\"buyer@example.com\",\"user_id\":\"42\"}");
        ServiceToken t = AliExpressTokenParser.apply(body, new ServiceToken(), Instant.parse("2026-11-20T10:00:00Z"));
        assertEquals("AT", t.getAccessToken());
        assertEquals("RT", t.getRefreshToken());
        assertEquals(LocalDateTime.of(2026, 12, 20, 10, 0), t.getExpiresAt());
        assertEquals(LocalDateTime.of(2027, 1, 19, 10, 0), t.getRefreshExpiresAt());
        assertEquals("buyer@example.com", t.getAccount());
        assertEquals("42", t.getAeUserId());
    }

    @Test
    void tokenWithRelativeExpiries() throws Exception {
        var body = MAPPER.readTree("{\"access_token\":\"AT\",\"refresh_token\":\"RT\",\"expires_in\":2592000,\"refresh_expires_in\":5184000}");
        Instant now = Instant.parse("2026-11-20T00:00:00Z");
        ServiceToken t = AliExpressTokenParser.apply(body, new ServiceToken(), now);
        assertEquals(LocalDateTime.of(2026, 12, 20, 0, 0), t.getExpiresAt());
        assertEquals(LocalDateTime.of(2027, 1, 19, 0, 0), t.getRefreshExpiresAt());
    }

    @Test
    void refreshWithoutNewRefreshTokenKeepsTheOldOne() throws Exception {
        ServiceToken t = new ServiceToken();
        t.setRefreshToken("OLD");
        t.setRefreshExpiresAt(LocalDateTime.of(2027, 1, 1, 0, 0));
        AliExpressTokenParser.apply(MAPPER.readTree("{\"access_token\":\"NEW\",\"expires_in\":100}"), t, Instant.now());
        assertEquals("NEW", t.getAccessToken());
        assertEquals("OLD", t.getRefreshToken());
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), t.getRefreshExpiresAt());
    }

    @Test
    void errorAnswerIsNeverSavedAsAToken() throws Exception {
        var body = MAPPER.readTree("{\"code\":\"InvalidCode\",\"message\":\"authorization code is invalid\"}");
        AliExpressException e = assertThrows(AliExpressException.class,
                () -> AliExpressTokenParser.apply(body, new ServiceToken(), Instant.now()));
        assertEquals(TOKEN_INVALID, e.getKind());
        assertTrue(e.getMessage().contains("authorization code is invalid"));
    }

    @Test
    void secondsGivenAsEpochAreUnderstood() throws Exception {
        var body = MAPPER.readTree("{\"access_token\":\"AT\",\"expire_time\":1797897600}");
        ServiceToken t = AliExpressTokenParser.apply(body, new ServiceToken(), Instant.now());
        assertEquals(LocalDateTime.ofEpochSecond(1797897600L, 0, ZoneOffset.UTC), t.getExpiresAt());
    }

    // ── connection state ──
    @Test
    void connectionStates() {
        AliExpressTokenService svc = new AliExpressTokenService(null, null, new AliExpressProperties());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        ServiceToken ok = token(now.plusDays(20), now.plusDays(50), 0);
        assertEquals(AliExpressTokenService.State.CONNECTED, svc.state(ok));

        ServiceToken soon = token(now.plusDays(20), now.plusDays(3), 0);
        assertEquals(AliExpressTokenService.State.RECONNECT_SOON, svc.state(soon));

        ServiceToken failing = token(now.plusHours(5), now.plusDays(40), 2);
        assertEquals(AliExpressTokenService.State.REFRESH_FAILING, svc.state(failing));

        ServiceToken failingButFine = token(now.plusDays(10), now.plusDays(40), 1);
        assertEquals(AliExpressTokenService.State.CONNECTED, svc.state(failingButFine));

        ServiceToken expired = token(now.minusDays(1), now.minusHours(1), 0);
        assertEquals(AliExpressTokenService.State.EXPIRED, svc.state(expired));

        ServiceToken accessExpiredButRenewable = token(now.minusHours(1), now.plusDays(30), 0);
        assertEquals(AliExpressTokenService.State.CONNECTED, svc.state(accessExpiredButRenewable));
    }

    private static ServiceToken token(LocalDateTime access, LocalDateTime refresh, int failures) {
        ServiceToken t = new ServiceToken();
        t.setAccessToken("AT");
        t.setRefreshToken("RT");
        t.setExpiresAt(access);
        t.setRefreshExpiresAt(refresh);
        t.setRefreshFailures(failures);
        return t;
    }
}
