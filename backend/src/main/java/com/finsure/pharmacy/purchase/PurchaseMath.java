package com.finsure.pharmacy.purchase;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Purchase amounts, line by line (gst.tax_calculation = LINE_LEVEL):
 * gross = quantity × rate; discount = gross × discount %; taxable = gross − discount;
 * intra-state CGST = SGST = taxable × rate / 2, inter-state IGST = taxable × rate; cess on taxable.
 * Free quantity carries no value, so the stock cost per pack is spread over quantity + free.
 * A REGULAR store claims the GST paid as input tax credit, so its stock cost is taxable / packs.
 * COMPOSITION and UNREGISTERED stores can't claim it: the GST and cess paid are part of the cost
 * (AS-2), so their stock cost is line total / packs.
 */
public final class PurchaseMath {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWO_HUNDRED = BigDecimal.valueOf(200);

    private PurchaseMath() {
    }

    public record LineAmounts(BigDecimal gross, BigDecimal discount, BigDecimal taxable, BigDecimal cgst,
                              BigDecimal sgst, BigDecimal igst, BigDecimal cess, BigDecimal total,
                              BigDecimal costPrice) {
    }

    public record Totals(BigDecimal gross, BigDecimal discount, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst,
                         BigDecimal igst, BigDecimal cess, BigDecimal roundOff, BigDecimal net) {
    }

    public static LineAmounts line(BigDecimal qty, BigDecimal free, BigDecimal rate, BigDecimal discountPercent,
                                   BigDecimal gstRate, BigDecimal cessRate, boolean intra, boolean itcEligible) {
        BigDecimal gross = money(qty.multiply(rate));
        BigDecimal discount = money(gross.multiply(discountPercent).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        BigDecimal taxable = gross.subtract(discount);
        return taxed(taxable, gross, discount, gstRate, cessRate, intra, qty.add(free), itcEligible);
    }

    /**
     * Amounts of goods valued at a known taxable amount (a purchase return line).
     * itcEligible: the GST paid is input tax credit and stays out of the stock cost.
     */
    public static LineAmounts taxed(BigDecimal taxable, BigDecimal gross, BigDecimal discount, BigDecimal gstRate,
                                    BigDecimal cessRate, boolean intra, BigDecimal packs, boolean itcEligible) {
        BigDecimal cgst = BigDecimal.ZERO.setScale(2);
        BigDecimal sgst = cgst;
        BigDecimal igst = cgst;
        if (intra) {
            cgst = money(taxable.multiply(gstRate).divide(TWO_HUNDRED, 6, RoundingMode.HALF_UP));
            sgst = cgst;
        } else {
            igst = money(taxable.multiply(gstRate).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        }
        BigDecimal cess = money(taxable.multiply(cessRate).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        BigDecimal total = taxable.add(cgst).add(sgst).add(igst).add(cess);
        BigDecimal costBasis = itcEligible ? taxable : total;
        BigDecimal cost = packs.signum() > 0 ? costBasis.divide(packs, 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        return new LineAmounts(gross, discount, taxable, cgst, sgst, igst, cess, total, cost);
    }

    /** Document totals, rounded to the nearest rupee. */
    public static Totals totals(List<LineAmounts> lines) {
        BigDecimal gross = BigDecimal.ZERO.setScale(2);
        BigDecimal discount = gross;
        BigDecimal taxable = gross;
        BigDecimal cgst = gross;
        BigDecimal sgst = gross;
        BigDecimal igst = gross;
        BigDecimal cess = gross;
        for (LineAmounts l : lines) {
            gross = gross.add(l.gross());
            discount = discount.add(l.discount());
            taxable = taxable.add(l.taxable());
            cgst = cgst.add(l.cgst());
            sgst = sgst.add(l.sgst());
            igst = igst.add(l.igst());
            cess = cess.add(l.cess());
        }
        BigDecimal exact = taxable.add(cgst).add(sgst).add(igst).add(cess);
        BigDecimal net = exact.setScale(0, RoundingMode.HALF_UP).setScale(2);
        return new Totals(gross, discount, taxable, cgst, sgst, igst, cess, net.subtract(exact), net);
    }

    public static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
