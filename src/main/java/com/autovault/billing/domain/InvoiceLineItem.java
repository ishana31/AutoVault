package com.autovault.billing.domain;

import com.autovault.shared.domain.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.math.BigDecimal;
import java.math.RoundingMode;

@Embeddable
public class InvoiceLineItem {

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 32)
    private LineItemCategory category;

    @Column(name = "description", nullable = false, length = 220)
    private String description;

    @Column(name = "quantity", nullable = false, precision = 12, scale = 2)
    private BigDecimal quantity;

    @Column(name = "amount_usd", nullable = false, precision = 12, scale = 2)
    private BigDecimal amountUsd;

    protected InvoiceLineItem() {
    }

    public InvoiceLineItem(
            LineItemCategory category,
            String description,
            BigDecimal quantity,
            Money amount) {
        this.category = category;
        this.description = description;
        this.quantity = quantity.setScale(2, RoundingMode.HALF_UP);
        this.amountUsd = amount.amount();
    }

    public LineItemCategory getCategory() {
        return category;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public Money getAmount() {
        return Money.usd(amountUsd);
    }
}
