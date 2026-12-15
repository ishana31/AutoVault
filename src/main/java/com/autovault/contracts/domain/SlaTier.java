package com.autovault.contracts.domain;

import com.autovault.shared.domain.Money;
import java.math.BigDecimal;

public enum SlaTier {
    STANDARD(new BigDecimal("0.00"), Money.usd("0.00")),
    PRIORITY(new BigDecimal("5.00"), Money.usd("15.00")),
    DEDICATED(new BigDecimal("12.00"), Money.usd("35.00"));

    private final BigDecimal tierDiscountPercent;
    private final Money perTripSlaFee;

    SlaTier(BigDecimal tierDiscountPercent, Money perTripSlaFee) {
        this.tierDiscountPercent = tierDiscountPercent;
        this.perTripSlaFee = perTripSlaFee;
    }

    public BigDecimal tierDiscountPercent() {
        return tierDiscountPercent;
    }

    public Money perTripSlaFee() {
        return perTripSlaFee;
    }
}
