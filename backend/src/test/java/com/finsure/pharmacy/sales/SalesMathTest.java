package com.finsure.pharmacy.sales;

import com.finsure.pharmacy.sales.SalesMath.LineAmounts;
import com.finsure.pharmacy.sales.SalesMath.Totals;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SalesMathTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void inclusivePriceExtractsTheTaxAndSplitsCgstSgst() {
        LineAmounts l = SalesMath.line(d("2"), d("45"), d("0"), d("5"), d("0"), true, true);
        assertThat(l.gross()).isEqualByComparingTo("90");
        assertThat(l.taxable()).isEqualByComparingTo("85.71");
        assertThat(l.cgst()).isEqualByComparingTo("2.15");
        assertThat(l.sgst()).isEqualByComparingTo("2.14");
        assertThat(l.total()).isEqualByComparingTo("90");
        assertThat(l.taxable().add(l.cgst()).add(l.sgst())).isEqualByComparingTo(l.total());
    }

    @Test
    void exclusivePriceAddsTaxAndInterStateIsIgst() {
        LineAmounts l = SalesMath.line(d("1"), d("100"), d("10"), d("12"), d("0"), false, false);
        assertThat(l.taxable()).isEqualByComparingTo("90");
        assertThat(l.igst()).isEqualByComparingTo("10.80");
        assertThat(l.total()).isEqualByComparingTo("100.80");
    }

    @Test
    void inclusiveWithCessKeepsTheTotal() {
        LineAmounts l = SalesMath.line(d("1"), d("119"), d("0"), d("18"), d("1"), true, true);
        assertThat(l.taxable()).isEqualByComparingTo("100");
        assertThat(l.cgst().add(l.sgst())).isEqualByComparingTo("18");
        assertThat(l.cess()).isEqualByComparingTo("1");
    }

    @Test
    void roundOffRules() {
        assertThat(SalesMath.round(d("80.49"), "NEAREST_1")).isEqualByComparingTo("80");
        assertThat(SalesMath.round(d("80.50"), "NEAREST_1")).isEqualByComparingTo("81");
        assertThat(SalesMath.round(d("80.30"), "NEAREST_0_50")).isEqualByComparingTo("80.50");
        assertThat(SalesMath.round(d("80.20"), "NEAREST_0_50")).isEqualByComparingTo("80");
        assertThat(SalesMath.round(d("80.99"), "DOWN_1")).isEqualByComparingTo("80");
        assertThat(SalesMath.round(d("80.99"), "NONE")).isEqualByComparingTo("80.99");
        Totals t = SalesMath.totals(List.of(SalesMath.line(d("1"), d("10.30"), d("0"), d("0"), d("0"), true, true)), "NEAREST_1");
        assertThat(t.roundOff()).isEqualByComparingTo("-0.30");
    }

    @Test
    void returnShareIsProportional() {
        LineAmounts l = SalesMath.line(d("2"), d("45"), d("0"), d("5"), d("0"), true, true);
        LineAmounts half = SalesMath.share(l, d("2"), d("1"));
        assertThat(half.taxable()).isEqualByComparingTo("42.86");
        assertThat(half.total()).isEqualByComparingTo("45.00");
        assertThat(SalesMath.share(l, d("2"), d("2"))).isEqualTo(l);
    }
}
