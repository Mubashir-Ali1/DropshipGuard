package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.example.bean.response.SupplierProductView;
import org.example.config.AliExpressProperties;
import org.example.entity.AliExpressProduct;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** Parsing a real saved aliexpress.ds.product.get answer, and how it is shown. */
class AliExpressProductParserTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode sample() throws Exception {
        try (InputStream in = AliExpressProductParserTest.class.getResourceAsStream("/aliexpress/product-sample.json")) {
            return MAPPER.readTree(in);
        }
    }

    @Test
    void parsesTheRealSample() throws Exception {
        AliExpressProduct p = AliExpressProductParser.parse(sample(), "1005012036359137", "US");
        assertEquals("1005012036359137", p.getProductId());
        assertEquals("US", p.getCountry());
        assertEquals("3256811850044385", p.getSubProductIds().get("US"));
        assertEquals("3256811850044385", p.getSubProductIdUs());
        assertTrue(p.getIdAliases().containsAll(java.util.List.of("1005012036359137", "3256811850044385")));
        assertTrue(p.getTitle().startsWith("6/12pcs Modern Printed"));
        assertEquals("onSelling", p.getProductStatus());
        assertTrue(p.getAvailable());
        assertEquals(7, p.getDeliveryTimeDays());
        assertEquals("Magical Factory Store", p.getStore().getStoreName());
        assertEquals(2, p.getSkus().size());
        var first = p.getSkus().get(0);
        assertEquals("12000057341129819", first.getSkuId());
        assertEquals(new BigDecimal("9.84"), first.getOfferSalePrice());
        assertEquals(new BigDecimal("20.93"), first.getSkuPrice());
        assertEquals(98, first.getAvailableStock());
        assertEquals("USD", first.getCurrency());
    }

    @Test
    void salesAndRatingAreRead() throws Exception {
        AliExpressProduct p = AliExpressProductParser.parse(sample(), "1005012036359137", "US");
        assertEquals(37, p.getSalesCount());
        assertEquals(0, p.getReviewCount());
        assertNull(p.getAvgRating(), "\"0.0\" with no reviews means not rated yet");
        assertEquals(1000, AliExpressProductParser.count("1,000+"));
        assertEquals(1200, AliExpressProductParser.count("1.2k"));
        assertNull(AliExpressProductParser.count("lots"));
    }

    @Test
    void wrappedAnswersAreUnwrapped() throws Exception {
        ObjectNode wrapped = MAPPER.createObjectNode();
        wrapped.set("aliexpress_ds_product_get_response", sample());
        AliExpressProduct p = AliExpressProductParser.parse(wrapped, "1005012036359137", "US");
        assertEquals(2, p.getSkus().size());
    }

    @Test
    void pastedSubIdBecomesAnAlias() throws Exception {
        AliExpressProduct p = AliExpressProductParser.parse(sample(), "3256811850044385", "US");
        assertEquals("1005012036359137", p.getProductId());
        assertTrue(p.getIdAliases().contains("3256811850044385"));
    }

    @Test
    void notAvailableForDropshipping() throws Exception {
        JsonNode body = MAPPER.readTree("{\"rsp_code\":404,\"rsp_msg\":\"product not exist\",\"code\":\"0\"}");
        AliExpressException e = assertThrows(AliExpressException.class, () -> AliExpressProductParser.parse(body, "1", "US"));
        assertEquals(AliExpressException.Kind.NOT_FOUND, e.getKind());
        assertEquals("product not exist", e.getAeCode());
    }

    @Test
    void offlineProductIsKeptButUnavailable() throws Exception {
        ObjectNode root = (ObjectNode) sample();
        ((ObjectNode) root.path("result").path("ae_item_base_info_dto")).put("product_status_type", "offline");
        AliExpressProduct p = AliExpressProductParser.parse(root, "1005012036359137", "US");
        assertFalse(p.getAvailable());
        assertTrue(p.getUnavailableReason().contains("offline"));
    }

    @Test
    void singleVariantWithEmptyAttributeIsFine() throws Exception {
        JsonNode body = MAPPER.readTree("{\"rsp_code\":200,\"code\":\"0\",\"result\":{"
                + "\"ae_item_base_info_dto\":{\"subject\":\"Lamp\",\"product_status_type\":\"onSelling\"},"
                + "\"ae_item_sku_info_dtos\":[{\"sku_id\":111,\"sku_attr\":\"\",\"offer_sale_price\":\"4.50\",\"sku_price\":\"6.00\","
                + "\"currency_code\":\"USD\",\"sku_available_stock\":3}]}}");
        AliExpressProduct p = AliExpressProductParser.parse(body, "1005000000000001", "UK");
        assertEquals("1005000000000001", p.getProductId());
        assertEquals("", p.getSkus().get(0).getSkuAttr());
        assertTrue(p.getAvailable());
    }

    @Test
    void viewSummarisesPricesStockAndWarnings() throws Exception {
        AliExpressProduct p = AliExpressProductParser.parse(sample(), "1005012036359137", "US");
        p.setLastFetchedAt(Instant.now().minusSeconds(600));
        SupplierProductService svc = new SupplierProductService(null, null, null, new AliExpressProperties());
        SupplierProductView v = svc.view(p, true, false);
        assertEquals("3256811850044385", v.getCountryProductId());
        assertEquals(new BigDecimal("5.19"), v.getPriceMin());
        assertEquals(new BigDecimal("9.84"), v.getPriceMax());
        assertEquals(102, v.getTotalStock());
        assertEquals(2, v.getVariantCount());
        assertEquals(2, v.getInStockVariants());
        assertEquals(10, v.getAgeMinutes());
        assertTrue(v.isFromCache());
        assertTrue(v.getWarnings().stream().anyMatch(w -> w.contains("Low stock")));
        assertTrue(v.getWarnings().stream().anyMatch(w -> w.contains("page-only discounts")));
        // The seller's own option name (shown to buyers) wins over the raw value.
        assertEquals("Pink", v.getVariants().get(0).getName());
        assertEquals("6pcs", v.getVariants().get(1).getName());
    }

    @Test
    void viewWarnsWhenEverythingIsOutOfStock() throws Exception {
        ObjectNode root = (ObjectNode) sample();
        root.path("result").path("ae_item_sku_info_dtos").forEach(n -> ((ObjectNode) n).put("sku_available_stock", 0));
        AliExpressProduct p = AliExpressProductParser.parse(root, "1005012036359137", "US");
        SupplierProductView v = new SupplierProductService(null, null, null, new AliExpressProperties()).view(p, false, false);
        assertEquals(0, v.getTotalStock());
        assertTrue(v.getWarnings().get(0).contains("Out of stock on AliExpress"));
    }
}
