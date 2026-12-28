package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;
import com.global.iop.api.IopRequest;
import lombok.RequiredArgsConstructor;
import org.example.bean.response.SupplierProductView;
import org.example.common.BusinessException;
import org.example.config.AliExpressProperties;
import org.example.entity.AliExpressProduct;
import org.example.entity.Sku;
import org.example.repository.AliExpressProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Looks up AliExpress dropshipping products: database first, AliExpress only when the reading is old.
 *
 * <ul>
 *   <li>A reading younger than the cache time (6 h) is reused. "Re-sync now" forces a new call, but never more
 *       than once every 2 minutes per product, so repeated clicks can't burn calls.</li>
 *   <li>If AliExpress is busy, unreachable or the connection is broken, the last reading is shown with a clear
 *       "from X minutes ago" note instead of an error (when there is one).</li>
 *   <li>A product AliExpress no longer sells is kept and shown as unavailable, with the reason.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class SupplierProductService {

    private static final Logger LOG = LoggerFactory.getLogger(SupplierProductService.class);
    static final String API_PRICE_NOTE = "Prices come from the AliExpress API and can differ slightly from the website, "
            + "because page-only discounts aren't included.";
    static final int LOW_STOCK = 10;

    private final AliExpressProductRepository repo;
    private final AliExpressGateway gateway;
    private final AliExpressTokenService tokenService;
    private final AliExpressProperties props;

    /**
     * @param country  ship-to country (prices, stock and delivery depend on it)
     * @param currency target currency AliExpress converts the prices to; each currency is cached separately
     */
    public SupplierProductView lookup(String productId, String country, String currency, boolean fresh) {
        Optional<AliExpressProduct> cached = repo.findFirstByCountryAndCurrencyAndIdAliasesContaining(country, currency, productId)
                .or(() -> repo.findFirstByProductIdAndCountryAndCurrency(productId, country, currency));
        Instant now = Instant.now();
        if (cached.isPresent() && cached.get().getLastFetchedAt() != null) {
            Duration age = Duration.between(cached.get().getLastFetchedAt(), now);
            boolean young = age.toHours() < props.getCacheTtlHours();
            boolean veryYoung = age.getSeconds() < props.getMinRefreshSeconds();
            if ((!fresh && young) || (fresh && veryYoung)) {
                SupplierProductView v = view(cached.get(), true, false);
                if (fresh && veryYoung) {
                    v.getWarnings().add(0, "Checked " + ago(age) + ", so the same reading is shown. You can check again in a couple of minutes.");
                }
                return v;
            }
        }

        AliExpressProduct reading;
        try {
            reading = fetch(productId, country, currency);
        } catch (AliExpressException e) {
            return handleFailure(e, cached.orElse(null), productId, country);
        }
        return view(save(reading, cached.orElse(null)), false, false);
    }

    private AliExpressProduct fetch(String productId, String country, String currency) {
        String token = tokenService.getValidAccessToken();
        IopRequest request = new IopRequest();
        request.setApiName("aliexpress.ds.product.get");
        request.addApiParameter("product_id", productId);
        request.addApiParameter("ship_to_country", country);
        request.addApiParameter("target_currency", currency);
        request.addApiParameter("target_language", props.getLanguage());
        JsonNode body = gateway.callBusiness(request, token);
        AliExpressProduct reading = AliExpressProductParser.parse(body, productId, country);
        reading.setCurrency(currency);
        return reading;
    }

    private SupplierProductView handleFailure(AliExpressException e, AliExpressProduct cached, String productId, String country) {
        if (e.getKind() == AliExpressException.Kind.NOT_FOUND) {
            if (cached != null) {
                cached.setAvailable(false);
                cached.setUnavailableReason(e.getMessage());
                cached.setLastFetchedAt(Instant.now());
                SupplierProductView v = view(save(cached, cached), false, false);
                v.getWarnings().add(0, "AliExpress no longer offers this product for dropshipping to " + country + ".");
                return v;
            }
            throw BusinessException.notFound(e.getMessage() + " (product " + productId + ", ship to " + country + ")");
        }
        if (cached != null) {
            SupplierProductView v = view(cached, true, true);
            v.getWarnings().add(0, e.getMessage() + " Showing the last reading from " + v.getAgeMinutes() + " minute(s) ago.");
            return v;
        }
        int code = e.needsAdmin() ? 503 : (e.isTemporary() ? 503 : 502);
        throw new BusinessException(code, e.getMessage());
    }

    /** Insert or update; a parallel lookup of the same product can hit the unique index, then we update instead. */
    private AliExpressProduct save(AliExpressProduct reading, AliExpressProduct existing) {
        Instant now = Instant.now();
        if (existing != null && reading != existing) {
            reading.setId(existing.getId());
            reading.setFirstFetchedAt(existing.getFirstFetchedAt() != null ? existing.getFirstFetchedAt() : existing.getLastFetchedAt());
            reading.setFetchCount((existing.getFetchCount() == null ? 0 : existing.getFetchCount()) + 1);
            if (existing.getIdAliases() != null) {
                existing.getIdAliases().stream().filter(Objects::nonNull)
                        .filter(a -> !reading.getIdAliases().contains(a)).forEach(reading.getIdAliases()::add);
            }
        }
        if (reading != existing) {
            reading.setLastFetchedAt(now);
            if (reading.getFirstFetchedAt() == null) {
                reading.setFirstFetchedAt(now);
            }
            if (reading.getFetchCount() == null) {
                reading.setFetchCount(1);
            }
        }
        try {
            return repo.save(reading);
        } catch (DuplicateKeyException dup) {
            AliExpressProduct winner = repo.findFirstByProductIdAndCountryAndCurrency(reading.getProductId(), reading.getCountry(), reading.getCurrency())
                    .orElseThrow(() -> dup);
            reading.setId(winner.getId());
            LOG.debug("Parallel lookup of {} / {} merged", reading.getProductId(), reading.getCountry());
            return repo.save(reading);
        }
    }

    // ================================================================ view

    SupplierProductView view(AliExpressProduct p, boolean fromCache, boolean stale) {
        SupplierProductView v = new SupplierProductView();
        v.setProductId(p.getProductId());
        String countryId = p.getSubProductIds() == null ? null : p.getSubProductIds().get(p.getCountry());
        v.setCountryProductId(countryId != null ? countryId : p.getProductId());
        v.setCountry(p.getCountry());
        v.setProductUrl("https://www.aliexpress.com/item/" + p.getProductId() + ".html");
        v.setTitle(p.getTitle());
        v.setImage(p.getMainImage());
        v.setStatus(p.getProductStatus());
        v.setAvailable(Boolean.TRUE.equals(p.getAvailable()) || (p.getAvailable() == null
                && AliExpressProductParser.ON_SELLING.equalsIgnoreCase(String.valueOf(p.getProductStatus()))));
        v.setUnavailableReason(v.isAvailable() ? null : p.getUnavailableReason());
        v.setDeliveryDays(p.getDeliveryTimeDays());
        v.setSalesCount(p.getSalesCount());
        v.setRating(p.getAvgRating());
        v.setReviewCount(p.getReviewCount());
        if (p.getStore() != null) {
            v.setStoreName(p.getStore().getStoreName());
            v.setStoreRating(p.getStore().getItemAsDescribedRating());
            v.setStoreShippingRating(p.getStore().getShippingSpeedRating());
            v.setStoreCommunicationRating(p.getStore().getCommunicationRating());
            v.setStoreCountry(p.getStore().getStoreCountryCode());
        }
        List<Sku> skus = p.getSkus() == null ? List.of() : p.getSkus();
        for (Sku s : skus) {
            SupplierProductView.Variant var = new SupplierProductView.Variant();
            var.setSkuId(s.getSkuId());
            var.setName(s.getVariantName() != null ? s.getVariantName() : (skus.size() == 1 ? "Default" : "Variant " + s.getSkuId()));
            BigDecimal price = s.getOfferSalePrice() != null ? s.getOfferSalePrice() : s.getSkuPrice();
            var.setPrice(price);
            var.setRegularPrice(s.getSkuPrice());
            int stock = s.getAvailableStock() == null ? 0 : Math.max(0, s.getAvailableStock());
            var.setStock(stock);
            var.setOutOfStock(stock <= 0);
            var.setImage(s.getSkuImage());
            v.getVariants().add(var);
            if (v.getCurrency() == null) {
                v.setCurrency(s.getCurrency());
            }
        }
        v.setVariantCount(v.getVariants().size());
        v.setSingleVariant(v.getVariantCount() == 1);
        v.setTotalStock(v.getVariants().stream().mapToInt(SupplierProductView.Variant::getStock).sum());
        v.setInStockVariants((int) v.getVariants().stream().filter(x -> !x.isOutOfStock()).count());
        v.setPriceMin(v.getVariants().stream().map(SupplierProductView.Variant::getPrice).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null));
        v.setPriceMax(v.getVariants().stream().map(SupplierProductView.Variant::getPrice).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
        v.setRegularPriceMin(v.getVariants().stream().map(SupplierProductView.Variant::getRegularPrice).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null));
        v.setRegularPriceMax(v.getVariants().stream().map(SupplierProductView.Variant::getRegularPrice).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
        if (v.getCurrency() == null) {
            v.setCurrency(p.getCurrency() != null ? p.getCurrency() : props.defaultCurrencyCode());
        }
        Instant fetched = p.getLastFetchedAt();
        v.setFetchedAt(fetched);
        v.setAgeMinutes(fetched == null ? 0 : Math.max(0, Duration.between(fetched, Instant.now()).toMinutes()));
        v.setFromCache(fromCache);
        v.setStale(stale);

        if (!v.isAvailable()) {
            v.getWarnings().add(v.getUnavailableReason() != null ? v.getUnavailableReason() : "This product isn't available on AliExpress right now.");
        } else if (v.getVariantCount() > 0 && v.getInStockVariants() == 0) {
            v.getWarnings().add("Out of stock on AliExpress (every variant). Pause or set your listing quantity to 0 to avoid cancellations.");
        } else if (v.getInStockVariants() < v.getVariantCount()) {
            v.getWarnings().add((v.getVariantCount() - v.getInStockVariants()) + " of " + v.getVariantCount() + " variants are out of stock.");
        }
        if (v.isAvailable() && v.getTotalStock() > 0 && v.getVariants().stream().anyMatch(x -> !x.isOutOfStock() && x.getStock() < LOW_STOCK)) {
            v.getWarnings().add("Low stock on some variants (under " + LOW_STOCK + " left).");
        }
        v.getWarnings().add(API_PRICE_NOTE);
        return v;
    }

    static String ago(Duration d) {
        long s = Math.max(0, d.getSeconds());
        if (s < 60) {
            return s + " second" + (s == 1 ? "" : "s") + " ago";
        }
        long m = s / 60;
        return m + " minute" + (m == 1 ? "" : "s") + " ago";
    }

    public long cachedCount() {
        return repo.count();
    }
}
