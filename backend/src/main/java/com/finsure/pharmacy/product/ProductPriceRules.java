package com.finsure.pharmacy.product;

import com.finsure.common.exception.BusinessException;

import java.math.BigDecimal;
import java.util.Set;

/**
 * Pricing and regulatory rules of a catalogue product.
 * <ul>
 *   <li>Nothing is sold above the MRP printed on the pack: selling price, PTR (price to
 *       retailer) and any store selling price are at most the MRP.</li>
 *   <li>PTS (price to stockist) is at most the PTR.</li>
 *   <li>Schedule H, H1, X and narcotic (NDPS) drugs are prescription-only.</li>
 * </ul>
 */
public final class ProductPriceRules {

    /** Schedules that always require a prescription (Drugs and Cosmetics Rules, NDPS Act). */
    public static final Set<String> PRESCRIPTION_SCHEDULES = Set.of("H", "H1", "X", "NARCOTIC");

    private ProductPriceRules() {
    }

    public static void validate(BigDecimal mrp, BigDecimal sellingPrice, BigDecimal ptr, BigDecimal pts) {
        if (sellingPrice.compareTo(mrp) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", "sellingPrice", "The selling price cannot exceed the MRP");
        }
        if (ptr != null && ptr.compareTo(mrp) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", "ptr", "The PTR cannot exceed the MRP");
        }
        if (pts != null && ptr != null && pts.compareTo(ptr) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", "pts", "The PTS cannot exceed the PTR");
        }
        if (pts != null && pts.compareTo(mrp) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", "pts", "The PTS cannot exceed the MRP");
        }
    }

    public static void validateStorePrice(BigDecimal storePrice, BigDecimal mrp) {
        if (storePrice != null && storePrice.compareTo(mrp) > 0) {
            throw BusinessException.badRequest("PRICE_RULE", "sellingPrice",
                    "The store selling price cannot exceed the MRP (" + mrp.toPlainString() + ")");
        }
    }

    /** Whether the product must be sold against a prescription. */
    public static boolean prescriptionRequired(String schedule, boolean requested) {
        return requested || PRESCRIPTION_SCHEDULES.contains(schedule);
    }
}
