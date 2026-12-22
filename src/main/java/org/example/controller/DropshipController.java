package org.example.controller;

import org.example.config.access.Access;
import org.example.config.access.Needs;
import org.example.config.access.Perm;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.example.Service.aliexpress.AliExpressRefParser;
import org.example.Service.aliexpress.ShipToCountry;
import org.example.Service.aliexpress.SourcingGuard;
import org.example.Service.aliexpress.SupplierProductService;
import org.example.Service.aliexpress.TargetCurrency;
import org.example.Util.URIs;
import org.example.bean.response.SupplierProductView;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.common.SlidingWindowLimiter;
import org.example.config.AdminKeyInterceptor;
import org.example.config.AliExpressProperties;
import org.example.entity.Client;
import org.example.repository.ClientRepository;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

/**
 * Dropshipping supplier lookups. Only for DROPSHIP products: an eBay item that is a stock item for the client is
 * refused (stock items are never checked against AliExpress).
 */
@RestController
@CrossOrigin(origins = "*")
@RequestMapping(URIs.BASE + "/dropship")
@Access
public class DropshipController {

    private final SupplierProductService productService;
    private final SourcingGuard sourcingGuard;
    private final AliExpressProperties props;
    private final ClientRepository clientRepository;
    private final SlidingWindowLimiter perIp;

    public DropshipController(SupplierProductService productService, SourcingGuard sourcingGuard, AliExpressProperties props,
                              ClientRepository clientRepository) {
        this.productService = productService;
        this.sourcingGuard = sourcingGuard;
        this.props = props;
        this.clientRepository = clientRepository;
        this.perIp = new SlidingWindowLimiter(props.getLookupsPerMinutePerIp(), 60_000L);
    }

    public record SourcingCheckView(String sourcingType, String itemId, String itemTitle, String message) {
    }

    @Operation(summary = "Look up an AliExpress dropshipping product",
            description = "ref = product link or number. country = ship-to (code or name; GB/UK both accepted). "
                    + "currency = price currency (e.g. USD, GBP, EUR). When country or currency is missing, the client's "
                    + "country / currency is used, then the defaults. A country or currency AliExpress can't price in falls "
                    + "back to the default with a warning. "
                    + "clientId + itemNumber (optional) make sure the eBay item isn't a stock item. "
                    + "fresh=true asks AliExpress again (at most once every 2 minutes per product).")
    @Needs({Perm.DROP_ADD, Perm.DROP_EDIT, Perm.DROP_PRODUCTS, Perm.PRICE_TRACKER})
    @GetMapping(value = "/aliexpress/product", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView lookup(@RequestParam(required = false) String ref,
                             @RequestParam(required = false) String country,
                             @RequestParam(required = false) String currency,
                             @RequestParam(required = false) String clientId,
                             @RequestParam(required = false) String itemNumber,
                             @RequestParam(defaultValue = "false") boolean fresh,
                             HttpServletRequest request) {
        String id = AliExpressRefParser.productId(ref);
        sourcingGuard.assertNotStock(clientId, itemNumber);
        // Exact prices depend on where it ships and the currency: the request first, then the client, then defaults.
        Client client = findClient(clientId);
        ShipToCountry.Resolved shipTo = ShipToCountry.resolve(firstNonBlank(country, client == null ? null : client.getClientCountry()),
                props.defaultCountryCode());
        TargetCurrency.Resolved cur = TargetCurrency.resolve(firstNonBlank(currency, client == null ? null : client.getClientCurrency()),
                props.defaultCurrencyCode());
        if (!perIp.tryAcquire(AdminKeyInterceptor.clientIp(request))) {
            throw new BusinessException(429, "Too many product lookups in a short time. Wait a minute and try again.");
        }
        SupplierProductView v = productService.lookup(id, shipTo.code(), cur.code(), fresh);
        if (cur.note() != null) {
            v.getWarnings().add(0, cur.note());
        }
        if (shipTo.note() != null) {
            v.getWarnings().add(0, shipTo.note());
        }
        String msg = v.isStale() ? "AliExpress couldn't be reached, so the last reading is shown"
                : !v.isAvailable() ? "This product isn't available on AliExpress right now"
                : v.isFromCache() ? "Supplier details loaded" : "Latest AliExpress price and stock loaded";
        return new CommonView(200, msg, v);
    }

    private Client findClient(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return null;
        }
        try {
            return clientRepository.findById(clientId.trim()).orElse(null);
        } catch (Exception e) {
            return null; // a bad id only means no client defaults
        }
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }

    @Operation(summary = "Is this eBay item a stock item?",
            description = "sourcingType = STOCK when the item is in the client's stock list (never checked against AliExpress), otherwise null.")
    @Needs({Perm.DROP_ADD, Perm.DROP_EDIT, Perm.DROP_PRODUCTS})
    @GetMapping(value = "/sourcing-check", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonView sourcingCheck(@RequestParam(required = false) String clientId, @RequestParam(required = false) String itemNumber) {
        SourcingGuard.Check c = sourcingGuard.check(clientId, itemNumber);
        return new CommonView(200, c.message(), new SourcingCheckView(c.type() == null ? null : c.type().name(), c.itemId(), c.itemTitle(), c.message()));
    }
}
