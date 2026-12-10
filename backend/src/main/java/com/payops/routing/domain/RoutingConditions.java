package com.payops.routing.domain;

import com.payops.shared.domain.DomainException;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a payment must look like for a rule to apply. Empty sets and null bounds mean "any".
 * Amount bounds are inclusive and compared in the payment's own currency.
 *
 * @param customerPrefix customer reference prefix (a customer segment such as {@code VIP-}), case-insensitive
 */
public record RoutingConditions(Set<String> currencies, Set<String> methods, Set<String> countries,
                                BigDecimal minAmount, BigDecimal maxAmount, String customerPrefix) {

    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3}$");
    private static final Pattern COUNTRY = Pattern.compile("^[A-Z]{2}$");
    private static final Pattern METHOD = Pattern.compile("^[A-Z_]{2,30}$");

    public RoutingConditions {
        currencies = normalise(currencies, CURRENCY, "currency");
        methods = normalise(methods, METHOD, "payment method");
        countries = normalise(countries, COUNTRY, "country");
        if (minAmount != null && minAmount.signum() < 0 || maxAmount != null && maxAmount.signum() < 0) {
            throw new DomainException("INVALID_ROUTING_RULE", "Amount bounds must not be negative");
        }
        if (minAmount != null && maxAmount != null && minAmount.compareTo(maxAmount) > 0) {
            throw new DomainException("INVALID_ROUTING_RULE", "The minimum amount must not exceed the maximum amount");
        }
        customerPrefix = customerPrefix == null || customerPrefix.isBlank() ? null : customerPrefix.trim();
        if (customerPrefix != null && customerPrefix.length() > 60) {
            throw new DomainException("INVALID_ROUTING_RULE", "The customer prefix may have at most 60 characters");
        }
    }

    public static RoutingConditions none() {
        return new RoutingConditions(Set.of(), Set.of(), Set.of(), null, null, null);
    }

    public boolean isEmpty() {
        return currencies.isEmpty() && methods.isEmpty() && countries.isEmpty() && minAmount == null
                && maxAmount == null && customerPrefix == null;
    }

    public boolean matches(RoutingContext payment) {
        if (!currencies.isEmpty() && !currencies.contains(payment.currency())) {
            return false;
        }
        if (!methods.isEmpty() && !methods.contains(payment.method())) {
            return false;
        }
        if (!countries.isEmpty() && (payment.country() == null || !countries.contains(payment.country()))) {
            return false;
        }
        if (minAmount != null && (payment.amount() == null || payment.amount().compareTo(minAmount) < 0)) {
            return false;
        }
        if (maxAmount != null && (payment.amount() == null || payment.amount().compareTo(maxAmount) > 0)) {
            return false;
        }
        return customerPrefix == null || payment.customerRef() != null
                && payment.customerRef().toLowerCase(Locale.ROOT).startsWith(customerPrefix.toLowerCase(Locale.ROOT));
    }

    private static Set<String> normalise(Set<String> values, Pattern pattern, String what) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String value : values) {
            if (value == null || value.isBlank()) {
                continue;
            }
            String v = value.trim().toUpperCase(Locale.ROOT);
            if (!pattern.matcher(v).matches()) {
                throw new DomainException("INVALID_ROUTING_RULE", "Invalid " + what + " '" + value + "'");
            }
            out.add(v);
        }
        return Set.copyOf(out);
    }
}
