package org.example.Util;

import org.example.common.BusinessException;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The optional parcel tracking number on a stock or dropshipping order.
 * Pasted values are tidied (quotes and spaces at the ends dropped, runs of spaces made one, upper case),
 * so "  lp00123456789cn " is saved as "LP00123456789CN".
 */
public final class TrackingNumber {

    public static final int MAX = 60;
    private static final Pattern ALLOWED = Pattern.compile("[A-Z0-9 ./-]+");
    private static final Pattern SPACES = Pattern.compile("[\\s\\u00A0\\u200B\\uFEFF]+");

    private TrackingNumber() {
    }

    /**
     * @param value what was typed, may be null
     * @return the tidy tracking number, or "" when none was given
     * @throws BusinessException 400 when it is too long or has characters a tracking number never has
     */
    public static String clean(String value) {
        if (value == null) {
            return "";
        }
        String v = StringUtils.cleanOrderNumber(value);
        v = SPACES.matcher(v).replaceAll(" ").trim().toUpperCase(Locale.ROOT);
        if (v.isEmpty() || v.equals("-") || v.equals("—")) {
            return "";
        }
        if (v.length() > MAX) {
            throw BusinessException.badRequest("A tracking number is at most " + MAX + " characters.");
        }
        if (!ALLOWED.matcher(v).matches() || v.chars().noneMatch(Character::isLetterOrDigit)) {
            throw BusinessException.badRequest("A tracking number uses letters and numbers only (spaces, - . / are fine).");
        }
        return v;
    }
}
