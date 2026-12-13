package org.example.Service.aliexpress;

import org.example.common.BusinessException;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns what a VA pastes (a product link in any AliExpress format, or a bare product id) into the product id.
 * Short / affiliate links can't be read without visiting them, so they get a clear "paste the full link" message.
 */
public final class AliExpressRefParser {

    private static final Pattern BARE_ID = Pattern.compile("^\\d{8,20}$");
    private static final Pattern ITEM_PATH = Pattern.compile("/(?:item|i|store/product|product)/(?:[^/]*/)?(\\d{8,20})(?:\\.html?)?(?:[/?#]|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUERY_ID = Pattern.compile("(?:^|[?&])(?:productId|product_id|itemId|item_id|objectId)=(\\d{8,20})(?:&|$)",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_LENGTH = 2_000;

    private AliExpressRefParser() {
    }

    public static String productId(String ref) {
        if (ref == null || ref.isBlank()) {
            throw BusinessException.badRequest("Paste the AliExpress product link (or the product number).");
        }
        String r = ref.trim();
        if (r.length() > MAX_LENGTH) {
            throw BusinessException.badRequest("That link is too long. Paste the plain AliExpress product link.");
        }
        if (BARE_ID.matcher(r).matches()) {
            return r;
        }
        if (r.chars().allMatch(Character::isDigit)) {
            throw BusinessException.badRequest("An AliExpress product number has 8 to 20 digits. Check the number, or paste the full link.");
        }
        String withScheme = r.matches("(?i)^https?://.*") ? r : "https://" + r;
        URI uri;
        try {
            uri = URI.create(withScheme.replace(" ", "%20"));
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("That doesn't look like a link. Paste the full AliExpress product link, e.g. "
                    + "https://www.aliexpress.com/item/1005001234567890.html");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!isAliExpressHost(host)) {
            throw BusinessException.badRequest("Only AliExpress product links can be checked for dropshipping"
                    + (host.isEmpty() ? "." : " (this link is from " + host + ")."));
        }
        if (host.startsWith("a.aliexpress.") || host.startsWith("s.click.") || host.startsWith("click.")) {
            throw BusinessException.badRequest("This is a short or affiliate link. Open it in your browser, then copy the full "
                    + "address from the product page (it contains /item/ and a long number).");
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        Matcher m = ITEM_PATH.matcher(path);
        if (m.find()) {
            return m.group(1);
        }
        String query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        Matcher q = QUERY_ID.matcher(query);
        if (q.find()) {
            return q.group(1);
        }
        throw BusinessException.badRequest("This AliExpress link doesn't point to a single product (it may be a store, search "
                + "or category page). Open the product and copy its link.");
    }

    static boolean isAliExpressHost(String host) {
        if (host.isEmpty()) {
            return false;
        }
        // aliexpress.com, www.aliexpress.us, m.aliexpress.ru, es.aliexpress.com, aliexpress.co.uk ...
        return host.equals("aliexpress.com") || host.contains(".aliexpress.") || host.startsWith("aliexpress.");
    }
}
