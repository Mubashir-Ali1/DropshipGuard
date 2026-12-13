package org.example.Service.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * PBKDF2-HMAC-SHA256 password hashes (JDK only, no extra library): "pbkdf2$iterations$salt$hash".
 * Verification is constant-time and keeps working when the iteration count is raised later.
 */
public final class PasswordHasher {

    static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();
    /** Used when the email is unknown, so a wrong email takes as long as a wrong password. */
    private static final String DUMMY = hash("not-a-real-password-" + System.nanoTime());

    private PasswordHasher() {
    }

    public static String hash(String password) {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] key = derive(password, salt, ITERATIONS);
        Base64.Encoder b64 = Base64.getEncoder().withoutPadding();
        return "pbkdf2$" + ITERATIONS + "$" + b64.encodeToString(salt) + "$" + b64.encodeToString(key);
    }

    public static boolean matches(String password, String stored) {
        if (password == null || stored == null) {
            return false;
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !"pbkdf2".equals(parts[0])) {
            return false;
        }
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            if (iterations < 1_000 || iterations > 5_000_000 || salt.length == 0 || expected.length == 0) {
                return false;
            }
            return MessageDigest.isEqual(derive(password, salt, iterations), expected);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Burns the same time as a real check (unknown email). */
    public static void dummyCheck(String password) {
        matches(password == null ? "" : password, DUMMY);
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 is not available", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** A readable temporary password: 12 characters without look-alikes (0/O, 1/l/I), always with a digit. */
    public static String temporaryPassword() {
        String letters = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz";
        String digits = "23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            String pool = (i == 4 || i == 9) ? digits : letters + digits;
            sb.append(pool.charAt(RANDOM.nextInt(pool.length())));
        }
        return sb.toString();
    }

    /** Null when fine, otherwise what is wrong (shown to the user). */
    public static String weakness(String password, String email, String name) {
        if (password == null || password.length() < 8) {
            return "Use at least 8 characters.";
        }
        if (password.length() > 128) {
            return "Use at most 128 characters.";
        }
        if (password.isBlank() || !password.equals(password.strip())) {
            return "Don't start or end the password with a space.";
        }
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean other = password.chars().anyMatch(c -> !Character.isLetter(c));
        if (!letter || !other) {
            return "Mix letters with numbers or symbols.";
        }
        String lower = password.toLowerCase();
        if (email != null && !email.isBlank() && lower.contains(email.toLowerCase().split("@")[0]) && email.split("@")[0].length() >= 4) {
            return "Don't use your email in the password.";
        }
        if (lower.equals("password1") || lower.equals("12345678a") || lower.startsWith("password") || lower.startsWith("qwerty")) {
            return "This password is too easy to guess.";
        }
        return null;
    }
}
