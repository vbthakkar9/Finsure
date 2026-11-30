package com.finsure.common.validation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BarcodesTest {

    @Test
    void recognisesValidGs1CheckDigits() {
        assertThat(Barcodes.isValid("8901030865275")).isTrue();   // EAN-13
        assertThat(Barcodes.isValid("4006381333931")).isTrue();   // EAN-13
        assertThat(Barcodes.isValid("036000291452")).isTrue();    // UPC-A
        assertThat(Barcodes.isValid("96385074")).isTrue();        // EAN-8
        assertThat(Barcodes.typeOf("8901030865275")).isEqualTo("EAN13");
        assertThat(Barcodes.typeOf("036000291452")).isEqualTo("UPC");
        assertThat(Barcodes.typeOf("96385074")).isEqualTo("EAN8");
    }

    @Test
    void rejectsWrongCheckDigitsAndCharacters() {
        assertThat(Barcodes.isValid("8901030865279")).isFalse();
        assertThat(Barcodes.isValid("036000291453")).isFalse();
        assertThat(Barcodes.isValid("96385075")).isFalse();
        assertThat(Barcodes.isValid("AB C")).isFalse();
        assertThat(Barcodes.isValid("123")).isFalse();
        assertThat(Barcodes.isValid(null)).isFalse();
    }

    @Test
    void acceptsOtherSymbologiesWithoutCheckDigit() {
        assertThat(Barcodes.isValid("PCM-500-STRIP")).isTrue();
        assertThat(Barcodes.isValid("1234567")).isTrue();
        assertThat(Barcodes.typeOf("PCM-500-STRIP")).isEqualTo("OTHER");
    }

    @Test
    void internalCodesAreValidEan13InTheInStoreRange() {
        String first = Barcodes.internalEan13(1);
        assertThat(first).hasSize(13).startsWith("200000000001");
        assertThat(Barcodes.isValid(first)).isTrue();
        assertThat(Barcodes.isValid(Barcodes.internalEan13(98_765_432_109L))).isTrue();
        assertThatThrownBy(() -> Barcodes.internalEan13(100_000_000_000L)).isInstanceOf(IllegalArgumentException.class);
    }
}
