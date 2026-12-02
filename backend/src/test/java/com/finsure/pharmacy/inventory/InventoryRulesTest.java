package com.finsure.pharmacy.inventory;

import com.finsure.pharmacy.inventory.report.InventoryQueryService;
import com.finsure.pharmacy.inventory.stock.StockMath;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryRulesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void weightedAverageCost() {
        assertThat(StockMath.weightedAverage(d("10"), d("20"), d("10"), d("30"))).isEqualByComparingTo("25");
        assertThat(StockMath.weightedAverage(d("0"), d("20"), d("4"), d("31.5"))).isEqualByComparingTo("31.5");
        assertThat(StockMath.weightedAverage(d("-2"), d("20"), d("4"), d("31.5"))).isEqualByComparingTo("31.5");
        assertThat(StockMath.weightedAverage(d("3"), d("10"), d("0"), d("99"))).isEqualByComparingTo("10");
        assertThat(StockMath.weightedAverage(d("3"), d("10"), d("1"), d("11"))).isEqualByComparingTo("10.25");
    }

    @Test
    void wholePacks() {
        assertThat(StockMath.isWhole(d("3.000"))).isTrue();
        assertThat(StockMath.isWhole(d("2.5"))).isFalse();
    }

    @Test
    void expiryStatus() {
        LocalDate today = LocalDate.of(2026, 12, 2);
        assertThat(InventoryQueryService.expiryStatus(today.minusDays(1), today, 90)).isEqualTo("EXPIRED");
        assertThat(InventoryQueryService.expiryStatus(today, today, 90)).isEqualTo("NEAR");
        assertThat(InventoryQueryService.expiryStatus(today.plusDays(90), today, 90)).isEqualTo("NEAR");
        assertThat(InventoryQueryService.expiryStatus(today.plusDays(91), today, 90)).isEqualTo("OK");
    }

    @Test
    void reorderSuggestion() {
        assertThat(InventoryQueryService.suggestedQuantity(d("3"), d("5"), d("10"), d("30"))).isEqualByComparingTo("30");
        assertThat(InventoryQueryService.suggestedQuantity(d("3"), d("5"), d("10"), null)).isEqualByComparingTo("8");
        assertThat(InventoryQueryService.suggestedQuantity(d("2.5"), d("5"), null, null)).isEqualByComparingTo("3");
        assertThat(InventoryQueryService.suggestedQuantity(d("9"), null, null, null)).isEqualByComparingTo("0");
    }

    @Test
    void financialYearLabels() {
        assertThat(InventorySupport.financialYear(LocalDate.of(2026, 12, 2), 4)).isEqualTo("26-27");
        assertThat(InventorySupport.financialYear(LocalDate.of(2027, 3, 31), 4)).isEqualTo("26-27");
        assertThat(InventorySupport.financialYear(LocalDate.of(2027, 4, 1), 4)).isEqualTo("27-28");
        assertThat(InventorySupport.financialYear(LocalDate.of(2026, 12, 2), 1)).isEqualTo("2026");
    }
}
