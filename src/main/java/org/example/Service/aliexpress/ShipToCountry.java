package org.example.Service.aliexpress;

import org.example.common.BusinessException;

import java.util.Locale;
import java.util.Set;

/**
 * Ship-to country for AliExpress calls. Prices, stock and delivery differ by country, so it is part of every
 * lookup. AliExpress uses "UK" for the United Kingdom (ISO says "GB"), so both are accepted and sent as "UK".
 * Clients often store their country as a name ("United Kingdom", "Pakistan"), so English names and 3-letter
 * codes are understood too.
 */
public final class ShipToCountry {

    private static final Set<String> SUPPORTED = Set.of(
            "US", "UK", "CA", "AU", "NZ", "IE", "DE", "FR", "ES", "IT", "NL", "BE", "LU", "AT", "CH", "PL", "PT", "SE", "NO",
            "DK", "FI", "CZ", "SK", "HU", "RO", "BG", "GR", "HR", "SI", "EE", "LV", "LT", "IL", "SA", "AE", "QA", "KW", "BH",
            "OM", "JP", "KR", "SG", "MY", "TH", "PH", "VN", "ID", "IN", "PK", "BR", "MX", "CL", "CO", "PE", "AR", "ZA", "TR",
            "UA", "MA", "EG", "NG", "KE");

    /** The country used for the call, and a note for the user when the asked-for one couldn't be used. */
    public record Resolved(String code, String note) {
    }

    private ShipToCountry() {
    }

    /** Strict (admin test): null or blank → the default; otherwise a supported country, or a friendly 400. */
    public static String normalize(String country, String fallback) {
        if (isBlank(country)) {
            return fallback;
        }
        String c = toCode(country);
        if (c == null || !SUPPORTED.contains(c)) {
            throw BusinessException.badRequest("Ship-to country \"" + country.trim() + "\" isn't supported. Use a 2-letter code such as US, UK, CA or AU.");
        }
        return c;
    }

    /**
     * Lenient (product lookups): a country AliExpress can't price for never blocks the lookup — the default is
     * used instead and the note says so.
     */
    public static Resolved resolve(String country, String fallback) {
        if (isBlank(country)) {
            return new Resolved(fallback, null);
        }
        String c = toCode(country);
        if (c != null && SUPPORTED.contains(c)) {
            return new Resolved(c, null);
        }
        return new Resolved(fallback, "AliExpress has no prices for shipping to \"" + country.trim() + "\", so prices are for "
                + fallback + ". Set a supported country on the client for exact prices.");
    }

    /** "gb", "GBR", "United Kingdom" → "UK"; "usa" → "US"; unknown → null. */
    static String toCode(String raw) {
        String c = raw.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", " ");
        switch (c) {
            case "GB", "GBR", "UNITED KINGDOM", "GREAT BRITAIN", "BRITAIN", "ENGLAND", "SCOTLAND", "WALES", "NORTHERN IRELAND":
                return "UK";
            case "USA", "UNITED STATES", "UNITED STATES OF AMERICA", "AMERICA":
                return "US";
            default:
                break;
        }
        if (c.matches("[A-Z]{2}")) {
            return c;
        }
        for (String iso : Locale.getISOCountries()) {
            Locale l = new Locale("", iso);
            boolean byName = l.getDisplayCountry(Locale.ENGLISH).equalsIgnoreCase(c);
            boolean byIso3 = c.length() == 3 && safeIso3(l).equals(c);
            if (byName || byIso3) {
                return "GB".equals(iso) ? "UK" : iso;
            }
        }
        return null;
    }

    private static String safeIso3(Locale l) {
        try {
            return l.getISO3Country();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank() || s.trim().equals("—") || s.trim().equals("-");
    }
}
