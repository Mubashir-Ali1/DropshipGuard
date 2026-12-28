package org.example.Service.impl;

import org.example.bean.requests.AddClientReqParam;
import org.example.entity.Client;
import org.example.enums.VatMode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/** Seller type, VAT and the monthly per-click ads cost of a client: checked and copied from the form. */
public final class ClientSellerSettings {

    static final BigDecimal MAX_FLAT_RATE = new BigDecimal("30");
    static final BigDecimal MAX_MONTHLY_ADS = new BigDecimal("1000000");

    private ClientSellerSettings() {
    }

    /**
     * Copies what the form sent onto the client. A field left out (null) keeps the saved value, so older forms that
     * don't know these settings change nothing.
     *
     * @return the reason it can't be saved, or null
     */
    static String apply(Client client, AddClientReqParam req, LocalDate today) {
        if (req.getSellerType() != null) {
            client.setSellerType(req.getSellerType());
        }
        if (req.getMonthlyAdsCost() != null) {
            BigDecimal ads = req.getMonthlyAdsCost();
            if (ads.signum() < 0) {
                return "The monthly ads cost can't be negative";
            }
            if (ads.compareTo(MAX_MONTHLY_ADS) > 0) {
                return "The monthly ads cost looks too high. Check for an extra digit.";
            }
            client.setMonthlyAdsCost(ads.setScale(2, RoundingMode.HALF_UP));
        }
        if (req.getVatMode() == null) {
            return null;
        }
        VatMode mode = req.getVatMode();
        if (mode == VatMode.NONE) {
            client.setVatMode(VatMode.NONE);
            client.setVatRate(null);
            client.setVatFrom(null);
            return null;
        }
        BigDecimal rate = null;
        if (mode == VatMode.FLAT_RATE) {
            rate = req.getVatRate();
            if (rate == null || rate.signum() <= 0 || rate.compareTo(MAX_FLAT_RATE) > 0) {
                return "Enter the flat rate percent (more than 0 and at most " + MAX_FLAT_RATE.toPlainString() + "%)";
            }
            rate = rate.setScale(2, RoundingMode.HALF_UP);
        }
        // Without a date VAT starts today: older orders may already have it inside "Other charges".
        LocalDate from = req.getVatFrom() != null ? req.getVatFrom()
                : client.getVatMode() != null && client.getVatMode() != VatMode.NONE && client.getVatFrom() != null ? client.getVatFrom() : today;
        if (from.isBefore(LocalDate.of(2000, 1, 1)) || from.isAfter(today.plusYears(2))) {
            return "Check the \"VAT from\" date";
        }
        client.setVatMode(mode);
        client.setVatRate(rate);
        client.setVatFrom(from);
        return null;
    }

    /**
     * VAT owed on a sale under the client's setting: STANDARD = 1/6 of the gross (20% included), FLAT_RATE = rate% of
     * the gross, nothing before the "VAT from" day or without a setting.
     */
    public static BigDecimal vatOn(Client client, BigDecimal gross, LocalDate orderDay) {
        if (client == null || gross == null || gross.signum() <= 0 || client.getVatMode() == null || client.getVatMode() == VatMode.NONE) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (client.getVatFrom() != null && orderDay != null && orderDay.isBefore(client.getVatFrom())) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (client.getVatMode() == VatMode.STANDARD) {
            return gross.divide(BigDecimal.valueOf(6), 2, RoundingMode.HALF_UP);
        }
        BigDecimal rate = client.getVatRate() == null ? BigDecimal.ZERO : client.getVatRate();
        return gross.multiply(rate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }
}
