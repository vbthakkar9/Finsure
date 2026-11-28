package com.finsure.common.validation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IndianTaxIdsTest {

    @Test
    void validGstinWithCorrectCheckDigit() {
        // Widely published sample GSTIN with a valid check digit.
        assertThat(IndianTaxIds.isValidGstin("27AAPFU0939F1ZV")).isTrue();
        assertThat(IndianTaxIds.gstinCheckDigit("27AAPFU0939F1Z")).isEqualTo('V');
    }

    @Test
    void rejectsWrongCheckDigitAndMalformedValues() {
        assertThat(IndianTaxIds.isValidGstin("27AAPFU0939F1ZW")).isFalse();
        assertThat(IndianTaxIds.isValidGstin("27aapfu0939f1zv")).isFalse();
        assertThat(IndianTaxIds.isValidGstin("27AAPFU0939F1Z")).isFalse();
        assertThat(IndianTaxIds.isValidGstin("00AAPFU0939F1ZV")).isFalse();
        assertThat(IndianTaxIds.isValidGstin(null)).isFalse();
    }

    @Test
    void extractsPanAndState() {
        assertThat(IndianTaxIds.panOf("27AAPFU0939F1ZV")).isEqualTo("AAPFU0939F");
        assertThat(IndianTaxIds.stateCodeOf("27AAPFU0939F1ZV")).isEqualTo("27");
        assertThat(IndianTaxIds.isValidPan("AAPFU0939F")).isTrue();
        assertThat(IndianTaxIds.isValidPan("AAPF0939F")).isFalse();
    }
}
