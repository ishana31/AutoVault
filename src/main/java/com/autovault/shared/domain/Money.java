package com.autovault.shared.domain;

import com.autovault.shared.exception.DomainRuleViolationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Locale;

/**
 * Currency-safe monetary value object standardized to scale 2 with HALF_UP rounding.
 */
public record Money(BigDecimal amount, Currency currency) {

    public static final Currency USD = Currency.getInstance("USD");
    public static final int SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    public Money {
        if (amount == null) {
            throw new DomainRuleViolationException("Monetary amount must not be null");
        }
        if (currency == null) {
            throw new DomainRuleViolationException("Currency must not be null");
        }
        amount = amount.setScale(SCALE, ROUNDING);
    }

    public static Money of(BigDecimal amount, Currency currency) {
        return new Money(amount, currency);
    }

    public static Money of(BigDecimal amount, String currencyCode) {
        if (currencyCode == null || currencyCode.isBlank()) {
            throw new DomainRuleViolationException("Currency code must not be blank");
        }
        try {
            return new Money(amount, Currency.getInstance(currencyCode.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ex) {
            throw new DomainRuleViolationException("Unsupported ISO-4217 currency code: " + currencyCode);
        }
    }

    public static Money usd(BigDecimal amount) {
        return new Money(amount, USD);
    }

    public static Money usd(String amount) {
        if (amount == null || amount.isBlank()) {
            throw new DomainRuleViolationException("Monetary amount string must not be blank");
        }
        return new Money(new BigDecimal(amount.trim()), USD);
    }

    public static Money usd(double amount) {
        return new Money(BigDecimal.valueOf(amount), USD);
    }

    public static Money zeroUsd() {
        return new Money(BigDecimal.ZERO, USD);
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO, currency);
    }

    public Money add(Money other) {
        requireSameCurrency(other);
        return new Money(this.amount.add(other.amount), this.currency);
    }

    public Money subtract(Money other) {
        requireSameCurrency(other);
        return new Money(this.amount.subtract(other.amount), this.currency);
    }

    public Money multiply(BigDecimal factor) {
        if (factor == null) {
            throw new DomainRuleViolationException("Multiplication factor must not be null");
        }
        return new Money(this.amount.multiply(factor), this.currency);
    }

    public Money multiply(long quantity) {
        return multiply(BigDecimal.valueOf(quantity));
    }

    public Money percentage(BigDecimal percent) {
        if (percent == null) {
            throw new DomainRuleViolationException("Percentage must not be null");
        }
        if (percent.compareTo(BigDecimal.ZERO) < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainRuleViolationException("Percentage must be between 0 and 100, got " + percent);
        }
        BigDecimal computed = this.amount.multiply(percent)
            .divide(BigDecimal.valueOf(100), 6, ROUNDING);
        return new Money(computed, this.currency);
    }

    public Money applyDiscountPercent(BigDecimal discountPercent) {
        return this.subtract(percentage(discountPercent)).maxZero();
    }

    public Money maxZero() {
        return isNegative() ? zero(this.currency) : this;
    }

    public boolean isNegative() {
        return this.amount.compareTo(BigDecimal.ZERO) < 0;
    }

    public boolean isPositive() {
        return this.amount.compareTo(BigDecimal.ZERO) > 0;
    }

    public boolean isZero() {
        return this.amount.compareTo(BigDecimal.ZERO) == 0;
    }

    public boolean greaterThan(Money other) {
        requireSameCurrency(other);
        return this.amount.compareTo(other.amount) > 0;
    }

    public String currencyCode() {
        return currency.getCurrencyCode();
    }

    private void requireSameCurrency(Money other) {
        if (other == null) {
            throw new DomainRuleViolationException("Compared/combined Money must not be null");
        }
        if (!this.currency.equals(other.currency)) {
            throw new DomainRuleViolationException(
                "Currency mismatch: cannot combine %s and %s"
                    .formatted(this.currency.getCurrencyCode(), other.currency.getCurrencyCode()));
        }
    }
}
