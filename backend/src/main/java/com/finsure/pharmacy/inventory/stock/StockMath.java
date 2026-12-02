package com.finsure.pharmacy.inventory.stock;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Stock arithmetic shared by the ledger and the reports. */
public final class StockMath {

    public static final int QTY_SCALE = 3;
    public static final int COST_SCALE = 4;

    private StockMath() {
    }

    /**
     * Moving weighted-average cost per pack after a receipt of {@code inQty} at {@code inCost}.
     * When the store had no (or negative) stock before, the receipt's cost becomes the average.
     */
    public static BigDecimal weightedAverage(BigDecimal qty, BigDecimal avgCost, BigDecimal inQty, BigDecimal inCost) {
        if (inQty.signum() <= 0) {
            return avgCost.setScale(COST_SCALE, RoundingMode.HALF_UP);
        }
        if (qty.signum() <= 0) {
            return inCost.setScale(COST_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal total = qty.multiply(avgCost).add(inQty.multiply(inCost));
        return total.divide(qty.add(inQty), COST_SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal value(BigDecimal qty, BigDecimal cost) {
        return qty.multiply(cost).setScale(2, RoundingMode.HALF_UP);
    }

    /** True when the quantity has no fractional part (packs that can't be sold loose). */
    public static boolean isWhole(BigDecimal qty) {
        return qty.stripTrailingZeros().scale() <= 0;
    }

    public static boolean hasValidScale(BigDecimal qty) {
        return qty.stripTrailingZeros().scale() <= QTY_SCALE;
    }
}
