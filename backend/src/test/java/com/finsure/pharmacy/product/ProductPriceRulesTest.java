package com.finsure.pharmacy.product;

import com.finsure.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductPriceRulesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void acceptsPricesWithinTheMrp() {
        assertThatCode(() -> ProductPriceRules.validate(d("50"), d("50"), d("40"), d("35"))).doesNotThrowAnyException();
        assertThatCode(() -> ProductPriceRules.validate(d("50"), d("45"), null, null)).doesNotThrowAnyException();
        assertThatCode(() -> ProductPriceRules.validateStorePrice(null, d("50"))).doesNotThrowAnyException();
    }

    @Test
    void refusesPricesAboveTheMrpAndPtsAbovePtr() {
        assertField(() -> ProductPriceRules.validate(d("50"), d("50.01"), null, null), "sellingPrice");
        assertField(() -> ProductPriceRules.validate(d("50"), d("45"), d("51"), null), "ptr");
        assertField(() -> ProductPriceRules.validate(d("50"), d("45"), d("40"), d("41")), "pts");
        assertField(() -> ProductPriceRules.validate(d("50"), d("45"), null, d("51")), "pts");
        assertField(() -> ProductPriceRules.validateStorePrice(d("60"), d("50")), "sellingPrice");
    }

    @Test
    void prescriptionSchedulesAlwaysRequireAPrescription() {
        assertThat(ProductPriceRules.prescriptionRequired("H", false)).isTrue();
        assertThat(ProductPriceRules.prescriptionRequired("H1", false)).isTrue();
        assertThat(ProductPriceRules.prescriptionRequired("X", false)).isTrue();
        assertThat(ProductPriceRules.prescriptionRequired("NARCOTIC", false)).isTrue();
        assertThat(ProductPriceRules.prescriptionRequired("G", false)).isFalse();
        assertThat(ProductPriceRules.prescriptionRequired("NONE", true)).isTrue();
    }

    private static void assertField(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String field) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getCode()).isEqualTo("PRICE_RULE");
            assertThat(e.getFieldErrors()).singleElement().satisfies(fe -> assertThat(fe.field()).isEqualTo(field));
        });
    }
}
