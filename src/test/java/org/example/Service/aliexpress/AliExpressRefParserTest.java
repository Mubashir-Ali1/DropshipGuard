package org.example.Service.aliexpress;

import org.example.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class AliExpressRefParserTest {

    @ParameterizedTest
    @CsvSource({
            "1005012739514785, 1005012739514785",
            "https://www.aliexpress.com/item/1005012739514785.html, 1005012739514785",
            "https://www.aliexpress.com/item/1005012739514785.html?spm=a2g0o.home.0.0&gatewayAdapt=glo2usa, 1005012739514785",
            "www.aliexpress.com/item/1005012739514785.html, 1005012739514785",
            "https://www.aliexpress.us/item/3256811850044385.html, 3256811850044385",
            "https://m.aliexpress.com/item/1005012739514785.html, 1005012739514785",
            "https://m.aliexpress.com/i/1005012739514785.html, 1005012739514785",
            "https://es.aliexpress.com/item/1005012739514785.html#reviews, 1005012739514785",
            "https://aliexpress.ru/item/1005012739514785.html, 1005012739514785",
            "https://www.aliexpress.com/item/1005012739514785, 1005012739514785",
            "https://www.aliexpress.com/p/detail.html?productId=1005012739514785, 1005012739514785",
            "  https://www.aliexpress.com/item/1005012739514785.html  , 1005012739514785"
    })
    void readsProductIds(String ref, String expected) {
        assertEquals(expected, AliExpressRefParser.productId(ref));
    }

    @Test
    void blankIsRejected() {
        BusinessException e = assertThrows(BusinessException.class, () -> AliExpressRefParser.productId("  "));
        assertEquals(400, e.getCode());
    }

    @Test
    void otherSitesAreRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> AliExpressRefParser.productId("https://www.amazon.com/dp/B0ABC12345"));
        assertTrue(e.getMessage().contains("Only AliExpress"));
        assertTrue(e.getMessage().contains("amazon.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://a.aliexpress.com/_mKDqXyz", "https://s.click.aliexpress.com/e/_DdABCde"})
    void shortLinksExplainWhatToDo(String ref) {
        BusinessException e = assertThrows(BusinessException.class, () -> AliExpressRefParser.productId(ref));
        assertTrue(e.getMessage().contains("short or affiliate"));
    }

    @Test
    void storePagesAreNotProducts() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> AliExpressRefParser.productId("https://www.aliexpress.com/store/1104265086"));
        assertTrue(e.getMessage().contains("single product"));
    }

    @Test
    void shortNumbersAreRejected() {
        BusinessException e = assertThrows(BusinessException.class, () -> AliExpressRefParser.productId("12345"));
        assertTrue(e.getMessage().contains("8 to 20 digits"));
    }

    @Test
    void hugeInputIsRejected() {
        assertThrows(BusinessException.class, () -> AliExpressRefParser.productId("https://www.aliexpress.com/item/" + "9".repeat(3000)));
    }
}
