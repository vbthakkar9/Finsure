package com.finsure.common.validation;

import java.util.regex.Pattern;

/** Format and checksum validation for Indian tax identifiers (GSTIN, PAN). */
public final class IndianTaxIds {

    private static final Pattern GSTIN = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern PAN = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final String CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private IndianTaxIds() {
    }

    public static String normalize(String value) {
        return value == null ? null : value.trim().toUpperCase();
    }

    /** Validates GSTIN structure, the state code range and the mod-36 check digit. */
    public static boolean isValidGstin(String gstin) {
        if (gstin == null || !GSTIN.matcher(gstin).matches()) {
            return false;
        }
        int state = Integer.parseInt(gstin.substring(0, 2));
        if (state < 1 || state > 99) {
            return false;
        }
        return gstin.charAt(14) == gstinCheckDigit(gstin.substring(0, 14));
    }

    /** Computes the GSTIN check character for the first 14 characters. */
    public static char gstinCheckDigit(String first14) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int value = CHARSET.indexOf(first14.charAt(i));
            int product = value * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return CHARSET.charAt((36 - sum % 36) % 36);
    }

    public static boolean isValidPan(String pan) {
        return pan != null && PAN.matcher(pan).matches();
    }

    /** PAN embedded in a GSTIN (characters 3-12). */
    public static String panOf(String gstin) {
        return gstin.substring(2, 12);
    }

    public static String stateCodeOf(String gstin) {
        return gstin.substring(0, 2);
    }
}
