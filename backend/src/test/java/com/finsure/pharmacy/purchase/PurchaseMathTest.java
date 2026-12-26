package com.finsure.pharmacy.purchase;

import com.finsure.pharmacy.purchase.PurchaseMath.LineAmounts;
import com.finsure.pharmacy.purchase.PurchaseMath.Totals;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PurchaseMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void intraStateLineWithDiscountAndFreeGoods() {
        LineAmounts l = PurchaseMath.line(d("10"), d("2"), d("30"), d("10"), d("5"), d("0"), true, true);
        assertThat(l.gross()).isEqualByComparingTo("300");
        assertThat(l.discount()).isEqualByComparingTo("30");
        assertThat(l.taxable()).isEqualByComparingTo("270");
        assertThat(l.cgst()).isEqualByComparingTo("6.75");
        assertThat(l.sgst()).isEqualByComparingTo("6.75");
        assertThat(l.igst()).isEqualByComparingTo("0");
        assertThat(l.total()).isEqualByComparingTo("283.50");
        assertThat(l.costPrice()).isEqualByComparingTo("22.50");
    }

    @Test
    void stockCostIncludesGstOnlyWhenNoInputTaxCredit() {
        // 10 × ₹100 at 12%: a regular store claims the ₹120 GST back, a composition store can't.
        LineAmounts regular = PurchaseMath.line(d("10"), d("0"), d("100"), d("0"), d("12"), d("0"), true, true);
        LineAmounts composition = PurchaseMath.line(d("10"), d("0"), d("100"), d("0"), d("12"), d("0"), true, false);
        assertThat(regular.total()).isEqualByComparingTo("1120");
        assertThat(composition.total()).isEqualByComparingTo("1120");
        assertThat(regular.costPrice()).isEqualByComparingTo("100.00");
        assertThat(composition.costPrice()).isEqualByComparingTo("112.00");

        // Free goods spread the cost: 10 + 2 packs.
        assertThat(PurchaseMath.line(d("10"), d("2"), d("100"), d("0"), d("12"), d("0"), true, true).costPrice())
                .isEqualByComparingTo("83.33");
        assertThat(PurchaseMath.line(d("10"), d("2"), d("100"), d("0"), d("12"), d("0"), true, false).costPrice())
                .isEqualByComparingTo("93.33");

        // Cess paid is part of the cost too when it can't be claimed.
        assertThat(PurchaseMath.line(d("1"), d("0"), d("100"), d("0"), d("18"), d("1"), false, false).costPrice())
                .isEqualByComparingTo("119.00");
    }

    @Test
    void interStateLineAndCess() {
        LineAmounts l = PurchaseMath.line(d("3"), d("0"), d("33.33"), d("0"), d("18"), d("1"), false, true);
        assertThat(l.taxable()).isEqualByComparingTo("99.99");
        assertThat(l.igst()).isEqualByComparingTo("18.00");
        assertThat(l.cess()).isEqualByComparingTo("1.00");
        assertThat(l.cgst()).isEqualByComparingTo("0");
    }

    @Test
    void totalsRoundToTheNearestRupee() {
        Totals t = PurchaseMath.totals(List.of(
                PurchaseMath.line(d("10"), d("2"), d("30"), d("10"), d("5"), d("0"), true, true),
                PurchaseMath.line(d("5"), d("0"), d("40"), d("0"), d("5"), d("0"), true, true)));
        assertThat(t.taxable()).isEqualByComparingTo("470");
        assertThat(t.cgst()).isEqualByComparingTo("11.75");
        assertThat(t.roundOff()).isEqualByComparingTo("0.50");
        assertThat(t.net()).isEqualByComparingTo("494");

        Totals down = PurchaseMath.totals(List.of(PurchaseMath.line(d("1"), d("0"), d("10.30"), d("0"), d("0"), d("0"), true, true)));
        assertThat(down.roundOff()).isEqualByComparingTo("-0.30");
        assertThat(down.net()).isEqualByComparingTo("10");
    }
}
