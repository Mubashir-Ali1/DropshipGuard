package org.example.Util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CleanOrderNumberTest {

    @Test
    void dropsQuotesCommasAndSpacesAtTheEdges() {
        assertEquals("12-15459-86883", StringUtils.cleanOrderNumber("\"\"\n12-15459-86883\"\""));
        assertEquals("12-15459-86883", StringUtils.cleanOrderNumber(",, 12-15459-86883 ,"));
        assertEquals("12-15459-86883", StringUtils.cleanOrderNumber(" \t'12-15459-86883';​"));
        assertEquals("12-15459-86883", StringUtils.cleanOrderNumber("“12-15459-86883”"));
        assertEquals("12-15459-86883", StringUtils.cleanOrderNumber("12-15459-86883"));
    }

    @Test
    void keepsTheMiddleAndHandlesEmptyValues() {
        assertEquals("12-15459 86883", StringUtils.cleanOrderNumber(" 12-15459 86883 "));
        assertEquals("", StringUtils.cleanOrderNumber("\" , \""));
        assertNull(StringUtils.cleanOrderNumber(null));
    }
}
