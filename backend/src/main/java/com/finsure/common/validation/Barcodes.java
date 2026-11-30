package com.finsure.common.validation;

import java.util.Locale;

/**
 * Barcode helpers. Numeric codes of 8, 12 or 13 digits are treated as EAN-8, UPC-A and EAN-13
 * and must carry a valid GS1 check digit; other codes (Code 128, internal labels) only need to
 * match the allowed character set.
 */
public final class Barcodes {

    public static final String ALLOWED = "^[A-Za-z0-9-]{4,64}$";

    private Barcodes() {
    }

    public static String normalize(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    /** EAN13, EAN8, UPC or OTHER, inferred from the shape of the code. */
    public static String typeOf(String barcode) {
        if (barcode == null || !barcode.chars().allMatch(Character::isDigit)) {
            return "OTHER";
        }
        return switch (barcode.length()) {
            case 13 -> "EAN13";
            case 12 -> "UPC";
            case 8 -> "EAN8";
            default -> "OTHER";
        };
    }

    /** True when the code has an allowed shape and, for EAN/UPC lengths, a correct check digit. */
    public static boolean isValid(String barcode) {
        if (barcode == null || !barcode.matches(ALLOWED)) {
            return false;
        }
        if ("OTHER".equals(typeOf(barcode))) {
            return true;
        }
        int expected = checkDigit(barcode.substring(0, barcode.length() - 1));
        return barcode.charAt(barcode.length() - 1) - '0' == expected;
    }

    /**
     * GS1 check digit for the digits before it: from the right, weights 3 and 1 alternate,
     * and the check digit brings the weighted sum to a multiple of 10.
     */
    public static int checkDigit(String digitsWithoutCheck) {
        int sum = 0;
        int weight = 3;
        for (int i = digitsWithoutCheck.length() - 1; i >= 0; i--) {
            int d = digitsWithoutCheck.charAt(i) - '0';
            if (d < 0 || d > 9) {
                throw new IllegalArgumentException("Digits only");
            }
            sum += d * weight;
            weight = weight == 3 ? 1 : 3;
        }
        return (10 - sum % 10) % 10;
    }

    /**
     * An EAN-13 in the GS1 restricted-circulation range for in-store use (prefix 2), built from a
     * running number: "2" + 11-digit number + check digit.
     */
    public static String internalEan13(long runningNumber) {
        if (runningNumber < 0 || runningNumber > 99_999_999_999L) {
            throw new IllegalArgumentException("Running number out of range");
        }
        String body = "2" + String.format("%011d", runningNumber);
        return body + checkDigit(body);
    }
}
