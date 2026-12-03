package com.finsure.pharmacy.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Sales amounts, line by line.
 *
 * <p>TAX_INCLUSIVE (the default, prices include GST as on the MRP): line net = quantity × price −
 * discount; taxable = net × 100 / (100 + GST + cess); the tax is net − taxable (with cess, GST is
 * taxable × rate and cess takes the remainder). TAX_EXCLUSIVE: taxable = net and tax is added.
 * Intra-state CGST = GST / 2 (rounded) and SGST takes the remainder, so they always add up;
 * inter-state the whole GST is IGST.
 */
public final class SalesMath {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private SalesMath() {
    }

    public record LineAmounts(BigDecimal gross, BigDecimal discount, BigDecimal taxable, BigDecimal cgst,
                              BigDecimal sgst, BigDecimal igst, BigDecimal cess, BigDecimal total) {
    }

    public record Totals(BigDecimal gross, BigDecimal discount, BigDecimal taxable, BigDecimal cgst, BigDecimal sgst,
                         BigDecimal igst, BigDecimal cess, BigDecimal roundOff, BigDecimal net) {
    }

    public static LineAmounts line(BigDecimal qty, BigDecimal price, BigDecimal discountPercent, BigDecimal gstRate,
                                   BigDecimal cessRate, boolean inclusive, boolean intra) {
        BigDecimal gross = money(qty.multiply(price));
        BigDecimal discount = money(gross.multiply(discountPercent).divide(HUNDRED, 6, RoundingMode.HALF_UP));
        BigDecimal net = gross.subtract(discount);
        BigDecimal taxable;
        BigDecimal gst;
        BigDecimal cess;
        BigDecimal total;
        if (inclusive) {
            BigDecimal divisor = HUNDRED.add(gstRate).add(cessRate);
            taxable = money(net.multiply(HUNDRED).divide(divisor, 6, RoundingMode.HALF_UP));
            BigDecimal tax = net.subtract(taxable);
            if (cessRate.signum() == 0) {
                gst = tax;
                cess = zero();
            } else {
                gst = money(taxable.multiply(gstRate).divide(HUNDRED, 6, RoundingMode.HALF_UP));
                cess = tax.subtract(gst);
            }
            total = net;
        } else {
            taxable = net;
            gst = money(taxable.multiply(gstRate).divide(HUNDRED, 6, RoundingMode.HALF_UP));
            cess = money(taxable.multiply(cessRate).divide(HUNDRED, 6, RoundingMode.HALF_UP));
            total = taxable.add(gst).add(cess);
        }
        return split(gross, discount, taxable, gst, cess, total, intra);
    }

    private static LineAmounts split(BigDecimal gross, BigDecimal discount, BigDecimal taxable, BigDecimal gst,
                                     BigDecimal cess, BigDecimal total, boolean intra) {
        if (intra) {
            BigDecimal cgst = gst.divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
            return new LineAmounts(gross, discount, taxable, cgst, gst.subtract(cgst), zero(), cess, total);
        }
        return new LineAmounts(gross, discount, taxable, zero(), zero(), gst, cess, total);
    }

    /** The share of a sold line that {@code part} of its {@code whole} quantity represents (a return). */
    public static LineAmounts share(LineAmounts line, BigDecimal whole, BigDecimal part) {
        if (part.compareTo(whole) == 0) {
            return line;
        }
        // The total and taxable value are shared; the GST is what is left, so the parts add up exactly.
        BigDecimal total = portion(line.total(), whole, part);
        BigDecimal taxable = portion(line.taxable(), whole, part);
        BigDecimal cess = portion(line.cess(), whole, part);
        BigDecimal gst = total.subtract(taxable).subtract(cess);
        return split(portion(line.gross(), whole, part), portion(line.discount(), whole, part), taxable, gst, cess,
                total, line.igst().signum() == 0);
    }

    private static BigDecimal portion(BigDecimal amount, BigDecimal whole, BigDecimal part) {
        return amount.multiply(part).divide(whole, 2, RoundingMode.HALF_UP);
    }

    public static Totals totals(List<LineAmounts> lines, String roundOffRule) {
        BigDecimal gross = zero();
        BigDecimal discount = zero();
        BigDecimal taxable = zero();
        BigDecimal cgst = zero();
        BigDecimal sgst = zero();
        BigDecimal igst = zero();
        BigDecimal cess = zero();
        BigDecimal exact = zero();
        for (LineAmounts l : lines) {
            gross = gross.add(l.gross());
            discount = discount.add(l.discount());
            taxable = taxable.add(l.taxable());
            cgst = cgst.add(l.cgst());
            sgst = sgst.add(l.sgst());
            igst = igst.add(l.igst());
            cess = cess.add(l.cess());
            exact = exact.add(l.total());
        }
        BigDecimal net = round(exact, roundOffRule);
        return new Totals(gross, discount, taxable, cgst, sgst, igst, cess, net.subtract(exact), net);
    }

    /** billing.round_off_rule: NONE, NEAREST_1, NEAREST_0_50 or DOWN_1. */
    public static BigDecimal round(BigDecimal amount, String rule) {
        BigDecimal r = switch (rule == null ? "NONE" : rule) {
            case "NEAREST_1" -> amount.setScale(0, RoundingMode.HALF_UP);
            case "NEAREST_0_50" -> amount.multiply(BigDecimal.valueOf(2)).setScale(0, RoundingMode.HALF_UP)
                    .divide(BigDecimal.valueOf(2), 2, RoundingMode.UNNECESSARY);
            case "DOWN_1" -> amount.setScale(0, RoundingMode.FLOOR);
            default -> amount;
        };
        return r.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2);
    }
}
