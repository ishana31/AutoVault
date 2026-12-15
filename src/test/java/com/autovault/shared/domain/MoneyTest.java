package com.autovault.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.autovault.shared.exception.DomainRuleViolationException;
import java.math.BigDecimal;
import java.util.Currency;
import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void roundsHalfUpToTwoDecimalPlacesAndSupportsArithmetic() {
        Money base = Money.usd("124.555");
        Money surcharge = Money.usd("15.444");

        assertThat(base.amount()).isEqualByComparingTo("124.56");
        assertThat(surcharge.amount()).isEqualByComparingTo("15.44");
        assertThat(base.add(surcharge)).isEqualTo(Money.usd("140.00"));
        assertThat(base.subtract(surcharge)).isEqualTo(Money.usd("109.12"));
    }

    @Test
    void computesPercentageAndTierDiscountsAccurately() {
        Money subtotal = Money.usd("333.33");
        Money twelvePercent = subtotal.percentage(new BigDecimal("12.5"));
        Money discounted = subtotal.applyDiscountPercent(new BigDecimal("12.5"));

        assertThat(twelvePercent).isEqualTo(Money.usd("41.67"));
        assertThat(discounted).isEqualTo(Money.usd("291.66"));
    }

    @Test
    void rejectsCrossCurrencyArithmetic() {
        Money usd = Money.usd("50.00");
        Money eur = Money.of(new BigDecimal("50.00"), Currency.getInstance("EUR"));

        assertThatThrownBy(() -> usd.add(eur))
            .isInstanceOf(DomainRuleViolationException.class)
            .hasMessageContaining("Currency mismatch: cannot combine USD and EUR");
    }

    @Test
    void clampsNegativeAmountsWithMaxZero() {
        Money negative = Money.usd("10.00").subtract(Money.usd("25.00"));

        assertThat(negative.isNegative()).isTrue();
        assertThat(negative.maxZero()).isEqualTo(Money.zeroUsd());
    }
}
