package io.github.iy88.project1.trade.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class SellerTradeStatsTests {

    @Test
    void usesTwoDecimalsWithHalfUpRounding() {
        assertThat(SellerTradeStats.average(9, 2)).isEqualByComparingTo(new BigDecimal("4.50"));
        assertThat(SellerTradeStats.average(13, 3)).isEqualByComparingTo(new BigDecimal("4.33"));
        assertThat(SellerTradeStats.average(14, 3)).isEqualByComparingTo(new BigDecimal("4.67"));
        assertThat(SellerTradeStats.average(5, 1)).isEqualByComparingTo(new BigDecimal("5.00"));
    }

    @Test
    void reportsNoAverageWithoutAnEffectiveRating() {
        assertThat(SellerTradeStats.average(0, 0)).isNull();
    }
}
