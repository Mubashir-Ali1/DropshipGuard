package org.example.Util;

import org.example.common.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TrackingNumberTest {

    @Test
    void emptyMeansNone() {
        assertEquals("", TrackingNumber.clean(null));
        assertEquals("", TrackingNumber.clean(""));
        assertEquals("", TrackingNumber.clean("   "));
        assertEquals("", TrackingNumber.clean("—"));
        assertEquals("", TrackingNumber.clean(" - "));
    }

    @Test
    void tidiesPastedValues() {
        assertEquals("LP00123456789CN", TrackingNumber.clean("  lp00123456789cn "));
        assertEquals("AB123456789GB", TrackingNumber.clean("\"AB123456789GB\","));
        assertEquals("1Z 999 AA1 01 2345 6784", TrackingNumber.clean("1z   999 AA1\t01 2345  6784"));
        assertEquals("H01-2345/67.8", TrackingNumber.clean("h01-2345/67.8"));
    }

    @Test
    void refusesWhatIsNotATrackingNumber() {
        assertThrows(BusinessException.class, () -> TrackingNumber.clean("abc<script>"));
        assertThrows(BusinessException.class, () -> TrackingNumber.clean("12#34"));
        assertThrows(BusinessException.class, () -> TrackingNumber.clean("--//.."));
        assertThrows(BusinessException.class, () -> TrackingNumber.clean("A".repeat(61)));
        assertEquals("A".repeat(60), TrackingNumber.clean("a".repeat(60)));
    }
}
