package org.example.Service.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Splits an order's shipping over its lines by number of units: every unit carries the same share.
 * Works in whole cents and hands leftover cents to the lines with the largest remainder, so the
 * shares always add up to exactly the shipping total.
 */
public final class ShippingSplitter {

    private ShippingSplitter() {
    }

    /**
     * @param shipping   total shipping (null or negative counts as zero)
     * @param quantities units per line (null or negative counts as zero)
     * @return each line's share, scale 2, same order as {@code quantities}. All zero when there are no units.
     */
    public static List<BigDecimal> split(BigDecimal shipping, List<Integer> quantities) {
        int n = quantities.size();
        List<BigDecimal> zeros = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            zeros.add(BigDecimal.ZERO.setScale(2));
        }
        long units = quantities.stream().mapToLong(ShippingSplitter::units).sum();
        if (shipping == null || shipping.signum() <= 0 || units == 0) {
            return zeros;
        }
        long cents = shipping.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();

        long[] share = new long[n];
        long[] remainder = new long[n];
        long given = 0;
        for (int i = 0; i < n; i++) {
            long weighted = cents * units(quantities.get(i));
            share[i] = weighted / units;
            remainder[i] = weighted % units;
            given += share[i];
        }
        long left = cents - given;
        List<Integer> byRemainder = IntStream.range(0, n).boxed()
                .filter(i -> units(quantities.get(i)) > 0)
                .sorted(Comparator.comparingLong((Integer i) -> remainder[i]).reversed().thenComparing(i -> i))
                .toList();
        for (int k = 0; left > 0 && !byRemainder.isEmpty(); k = (k + 1) % byRemainder.size(), left--) {
            share[byRemainder.get(k)]++;
        }

        List<BigDecimal> result = new ArrayList<>(n);
        for (long s : share) {
            result.add(BigDecimal.valueOf(s, 2));
        }
        return result;
    }

    /** Shipping carried by one unit, for display (4 decimals). Zero when there are no units. */
    public static BigDecimal perUnit(BigDecimal shipping, long units) {
        if (shipping == null || shipping.signum() <= 0 || units <= 0) {
            return BigDecimal.ZERO.setScale(4);
        }
        return shipping.divide(BigDecimal.valueOf(units), 4, RoundingMode.HALF_UP);
    }

    private static long units(Integer qty) {
        return qty == null || qty < 0 ? 0 : qty;
    }
}
