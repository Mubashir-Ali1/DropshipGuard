package org.example.Service.dropship;

import org.example.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A dropshipping product's supplier link is optional and may point to any shop. */
class SupplierLinkTest {

    @Test
    void noLinkIsFine() {
        assertNull(DropshipDataService.supplierProductId(""));
    }

    @Test
    void aliExpressProductLinkGivesTheProductId() {
        assertEquals("1005001234567890", DropshipDataService.supplierProductId("https://www.aliexpress.com/item/1005001234567890.html"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://www.cjdropshipping.com/product/led-lamp-p-123.html",
            "www.amazon.com/dp/B0ABC12345",
            "https://www.aliexpress.com/store/1104265086",
            "http://supplier.example.co.uk/item?id=5"
    })
    void otherShopLinksAreKeptWithoutAnId(String link) {
        assertNull(DropshipDataService.supplierProductId(link));
    }

    @ParameterizedTest
    @ValueSource(strings = {"lamp", "led lamp from cj", "12345", "https://localhost"})
    void textThatIsNotALinkIsRefused(String text) {
        assertThrows(BusinessException.class, () -> DropshipDataService.supplierProductId(text));
    }

    @Test
    void overlongLinkIsRefused() {
        String link = "https://shop.example.com/" + "a".repeat(DropshipDataService.MAX_SUPPLIER_LINK);
        assertThrows(BusinessException.class, () -> DropshipDataService.supplierProductId(link));
    }
}
