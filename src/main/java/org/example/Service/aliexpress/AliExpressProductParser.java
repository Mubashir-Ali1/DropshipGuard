package org.example.Service.aliexpress;

import com.fasterxml.jackson.databind.JsonNode;
import org.example.entity.AliExpressProduct;
import org.example.entity.Sku;
import org.example.entity.SkuProperty;
import org.example.entity.StoreInfo;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads an {@code aliexpress.ds.product.get} answer into an {@link AliExpressProduct}. Pure, unit-tested with a
 * real saved answer.
 *
 * <ul>
 *   <li>A non-200 {@code rsp_code} or a missing result means AliExpress won't sell it for dropshipping to that
 *       country → {@link AliExpressException.Kind#NOT_FOUND}.</li>
 *   <li>Variants are identified by {@code sku_id}; an empty {@code sku_attr} is normal for single-variant products.</li>
 *   <li>Any status other than "onSelling" marks the product unavailable (kept, so the VA sees why).</li>
 * </ul>
 */
public final class AliExpressProductParser {

    public static final String ON_SELLING = "onSelling";

    private AliExpressProductParser() {
    }

    public static AliExpressProduct parse(JsonNode root, String requestedId, String country) {
        JsonNode body = unwrap(root);
        int rspCode = body.path("rsp_code").asInt(0);
        JsonNode result = body.path("result");
        if (rspCode != 200 || result.isMissingNode() || result.isNull() || !result.isObject()) {
            String msg = body.path("rsp_msg").asText("");
            throw new AliExpressException(AliExpressException.Kind.NOT_FOUND,
                    AliExpressErrors.friendly(AliExpressException.Kind.NOT_FOUND), msg.isBlank() ? String.valueOf(rspCode) : msg, null);
        }

        AliExpressProduct p = new AliExpressProduct();
        p.setCountry(country);

        JsonNode idConv = result.path("product_id_converter_result");
        String main = idConv.path("main_product_id").asText("");
        p.setProductId(main.isBlank() ? requestedId : main);
        Map<String, String> subs = new LinkedHashMap<>();
        JsonNode subNode = idConv.path("sub_product_id");
        if (subNode.isObject()) {
            subNode.fields().forEachRemaining(e -> {
                String v = e.getValue().asText("");
                if (!v.isBlank()) {
                    subs.put(e.getKey().toUpperCase(), v);
                }
            });
        }
        p.setSubProductIds(subs);
        if (subs.containsKey("US")) {
            p.setSubProductIdUs(subs.get("US"));
        }
        Set<String> aliases = new LinkedHashSet<>();
        aliases.add(p.getProductId());
        if (requestedId != null && !requestedId.isBlank()) {
            aliases.add(requestedId);
        }
        aliases.addAll(subs.values());
        p.setIdAliases(new ArrayList<>(aliases));

        JsonNode base = result.path("ae_item_base_info_dto");
        p.setTitle(text(base, "subject"));
        p.setProductStatus(text(base, "product_status_type"));
        long catId = base.path("category_id").asLong(0);
        if (catId > 0) {
            p.setCategoryId(catId);
        }
        p.setSalesCount(count(text(base, "sales_count")));
        Double rating = dbl(text(base, "avg_evaluation_rating"));
        Integer reviews = count(text(base, "evaluation_count"));
        p.setReviewCount(reviews);
        // AliExpress sends "0.0" for products nobody has rated yet: that's "no rating", not a 0-star product.
        p.setAvgRating(rating == null || rating <= 0 || reviews == null || reviews == 0 ? null : Math.min(5.0, rating));

        String images = text(result.path("ae_multimedia_info_dto"), "image_urls");
        if (images != null) {
            for (String part : images.split(";")) {
                if (!part.isBlank()) {
                    p.setMainImage(part.trim());
                    break;
                }
            }
        }

        JsonNode storeNode = result.path("ae_store_info");
        if (storeNode.isObject()) {
            StoreInfo store = new StoreInfo();
            long storeId = storeNode.path("store_id").asLong(0);
            if (storeId > 0) {
                store.setStoreId(storeId);
            }
            store.setStoreName(text(storeNode, "store_name"));
            store.setStoreCountryCode(text(storeNode, "store_country_code"));
            store.setShippingSpeedRating(dbl(text(storeNode, "shipping_speed_rating")));
            store.setCommunicationRating(dbl(text(storeNode, "communication_rating")));
            store.setItemAsDescribedRating(dbl(text(storeNode, "item_as_described_rating")));
            p.setStore(store);
        }

        JsonNode logistics = result.path("logistics_info_dto");
        int days = logistics.path("delivery_time").asInt(0);
        if (days > 0) {
            p.setDeliveryTimeDays(days);
        }
        p.setShipToCountry(text(logistics, "ship_to_country"));

        String weight = text(result.path("package_info_dto"), "gross_weight");
        if (weight != null) {
            p.setGrossWeight(dbl(weight));
        }

        p.setSkus(skus(result.path("ae_item_sku_info_dtos")));

        boolean onSale = ON_SELLING.equalsIgnoreCase(p.getProductStatus() == null ? "" : p.getProductStatus());
        boolean hasVariants = p.getSkus() != null && !p.getSkus().isEmpty();
        p.setAvailable(onSale && hasVariants);
        if (!onSale) {
            p.setUnavailableReason("AliExpress lists this product as \"" + (p.getProductStatus() == null ? "unknown" : p.getProductStatus())
                    + "\", so it can't be ordered right now.");
        } else if (!hasVariants) {
            p.setUnavailableReason("AliExpress returned no variants (price/stock) for this product.");
        }
        return p;
    }

    /** Some gateways wrap the answer as {"aliexpress_ds_product_get_response": {...}}. */
    static JsonNode unwrap(JsonNode root) {
        if (root != null && root.isObject() && root.size() == 1) {
            var it = root.fields();
            var only = it.next();
            if (only.getKey().endsWith("_response") && only.getValue().isObject()) {
                return only.getValue();
            }
        }
        return root;
    }

    private static List<Sku> skus(JsonNode arr) {
        List<Sku> out = new ArrayList<>();
        if (!arr.isArray()) {
            return out;
        }
        for (JsonNode n : arr) {
            Sku s = new Sku();
            s.setSkuId(text(n, "sku_id"));
            s.setSkuAttr(n.path("sku_attr").asText(""));
            s.setOfferSalePrice(money(text(n, "offer_sale_price")));
            s.setSkuPrice(money(text(n, "sku_price")));
            s.setCurrency(text(n, "currency_code"));
            s.setAvailableStock(Math.max(0, n.path("sku_available_stock").asInt(0)));
            if (n.has("price_include_tax")) {
                s.setPriceIncludeTax(n.path("price_include_tax").asBoolean());
            }
            List<SkuProperty> props = new ArrayList<>();
            StringBuilder name = new StringBuilder();
            JsonNode propArr = n.path("ae_sku_property_dtos");
            if (propArr.isArray()) {
                for (JsonNode pr : propArr) {
                    String pName = text(pr, "sku_property_name");
                    String value = text(pr, "sku_property_value");
                    String def = text(pr, "property_value_definition_name");
                    props.add(new SkuProperty(pName, value, def));
                    String label = def != null ? def : value;
                    if (label != null) {
                        if (!name.isEmpty()) {
                            name.append(" / ");
                        }
                        name.append(label);
                    }
                    if (s.getSkuImage() == null) {
                        s.setSkuImage(text(pr, "sku_image"));
                    }
                }
            }
            s.setProperties(props);
            s.setVariantName(name.isEmpty() ? null : name.toString());
            if (s.getSkuId() != null) {
                out.add(s);
            }
        }
        return out;
    }

    private static String text(JsonNode n, String field) {
        if (n == null) {
            return null;
        }
        String v = n.path(field).asText("");
        return v.isBlank() ? null : v.trim();
    }

    private static BigDecimal money(String v) {
        if (v == null) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(v.trim());
            return d.signum() < 0 ? null : d;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "37" → 37, "1,000+" → 1000, "1.2k" → 1200; anything else → null. */
    static Integer count(String v) {
        if (v == null) {
            return null;
        }
        String s = v.trim().toLowerCase().replace(",", "").replace("+", "");
        try {
            double mult = 1;
            if (s.endsWith("k")) {
                mult = 1_000;
                s = s.substring(0, s.length() - 1);
            } else if (s.endsWith("m")) {
                mult = 1_000_000;
                s = s.substring(0, s.length() - 1);
            }
            double d = Double.parseDouble(s) * mult;
            return d < 0 || d > Integer.MAX_VALUE ? null : (int) Math.round(d);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double dbl(String v) {
        if (v == null) {
            return null;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
