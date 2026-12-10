package com.payops.schedule.domain;

import com.payops.payment.domain.Money;
import com.payops.payment.domain.PaymentMethod;
import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * The payment every occurrence of a schedule creates. Amount and currency are validated as
 * {@link Money} (positive, within the currency's minor units).
 */
public record PaymentTemplate(BigDecimal amount, String currency, PaymentMethod method, String providerCode,
                              String customerRef, String description, String country) {

    public PaymentTemplate {
        Money money = new Money(amount, currency == null || currency.isBlank() ? "SAR" : currency.trim());
        amount = money.amount();
        currency = money.currency();
        if (method == null) {
            throw new DomainException("INVALID_SCHEDULE", "A payment method is required");
        }
        providerCode = required(providerCode, "A provider code is required", 50);
        customerRef = required(customerRef, "A customer reference is required", 100);
        description = description == null || description.isBlank() ? null : description.trim();
        if (description != null && description.length() > 500) {
            throw new DomainException("INVALID_SCHEDULE", "The description is limited to 500 characters");
        }
        if (country != null && !country.isBlank()) {
            country = country.trim().toUpperCase(Locale.ROOT);
            if (!country.matches("[A-Z]{2}")) {
                throw new DomainException("INVALID_SCHEDULE", "Country must be an ISO 3166 alpha-2 code");
            }
        } else {
            country = null;
        }
    }

    private static String required(String value, String message, int max) {
        if (value == null || value.isBlank()) {
            throw new DomainException("INVALID_SCHEDULE", message);
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new DomainException("INVALID_SCHEDULE", message + " (at most " + max + " characters)");
        }
        return trimmed;
    }
}
