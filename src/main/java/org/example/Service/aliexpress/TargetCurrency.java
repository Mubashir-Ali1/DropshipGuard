package org.example.Service.aliexpress;

import java.util.Locale;
import java.util.Set;

/**
 * Currency AliExpress should quote prices in (target_currency of aliexpress.ds.product.get). AliExpress only
 * converts to a fixed list; any other currency (e.g. PKR) falls back to the default and the note says so, so a
 * client's currency never blocks a lookup.
 */
public final class TargetCurrency {

    /** Currencies aliexpress.ds.product.get accepts as target_currency. */
    static final Set<String> SUPPORTED = Set.of(
            "USD", "GBP", "CAD", "EUR", "UAH", "MXN", "TRY", "RUB", "BRL", "AUD", "INR", "JPY", "IDR", "SEK", "KRW");

    public record Resolved(String code, String note) {
    }

    private TargetCurrency() {
    }

    public static Resolved resolve(String currency, String fallback) {
        if (currency == null || currency.isBlank()) {
            return new Resolved(fallback, null);
        }
        String c = currency.trim().toUpperCase(Locale.ROOT);
        if (!c.matches("[A-Z]{3}")) {
            return new Resolved(fallback, "\"" + currency.trim() + "\" isn't a currency code, so prices are in " + fallback + ".");
        }
        if (SUPPORTED.contains(c)) {
            return new Resolved(c, null);
        }
        return new Resolved(fallback, "AliExpress doesn't quote prices in " + c + ", so they are shown in " + fallback + ".");
    }
}
