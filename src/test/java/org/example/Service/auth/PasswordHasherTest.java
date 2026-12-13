package org.example.Service.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PasswordHasherTest {

    @Test
    void hashAndVerify() {
        String h = PasswordHasher.hash("Secret123!");
        assertTrue(h.startsWith("pbkdf2$"));
        assertTrue(PasswordHasher.matches("Secret123!", h));
        assertFalse(PasswordHasher.matches("secret123!", h));
        assertFalse(PasswordHasher.matches("", h));
        assertNotEquals(h, PasswordHasher.hash("Secret123!"), "salted: same password, different hash");
    }

    @Test
    void brokenOrForeignHashesNeverMatch() {
        assertFalse(PasswordHasher.matches("x", null));
        assertFalse(PasswordHasher.matches("x", "plain"));
        assertFalse(PasswordHasher.matches("x", "pbkdf2$abc$def$ghi"));
        assertFalse(PasswordHasher.matches("x", "pbkdf2$10$AAAA$AAAA"));
        assertFalse(PasswordHasher.matches(null, PasswordHasher.hash("x1234567")));
    }

    @Test
    void temporaryPasswordsAreReadableAndStrong() {
        for (int i = 0; i < 50; i++) {
            String p = PasswordHasher.temporaryPassword();
            assertEquals(12, p.length());
            assertNull(PasswordHasher.weakness(p, "va@example.com", "VA"), p);
            assertFalse(p.matches(".*[0OIl1].*"), p);
        }
    }

    @Test
    void weakPasswordsAreExplained() {
        assertEquals("Use at least 8 characters.", PasswordHasher.weakness("abc1", null, null));
        assertEquals("Mix letters with numbers or symbols.", PasswordHasher.weakness("abcdefghij", null, null));
        assertEquals("Mix letters with numbers or symbols.", PasswordHasher.weakness("1234567890", null, null));
        assertNotNull(PasswordHasher.weakness(" Secret123", null, null));
        assertNotNull(PasswordHasher.weakness("Password123", null, null));
        assertNotNull(PasswordHasher.weakness("sarah2024!", "sarah@example.com", null));
        assertNull(PasswordHasher.weakness("Blue-Train-42", "va@example.com", "VA"));
    }

    @Test
    void roles() {
        assertEquals("OWNER", AuthService.normalizeRole("Admin"));
        assertEquals("OWNER", AuthService.normalizeRole("owner"));
        assertEquals("VA", AuthService.normalizeRole(null));
        assertEquals("VA", AuthService.normalizeRole("anything"));
    }
}
