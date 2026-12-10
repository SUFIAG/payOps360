package com.payops.billing.domain;

import com.payops.shared.domain.DomainException;

import java.util.Locale;
import java.util.regex.Pattern;

/** The tenant's legal buyer details printed on its invoices. */
public record BillingProfile(String legalName, String vatNumber, String crNumber, String addressLine, String city,
                             String postalCode, String country, String billingEmail) {

    /** Saudi VAT registration number: 15 digits, starting and ending with 3. */
    private static final Pattern SA_VAT = Pattern.compile("3\\d{13}3");
    private static final Pattern OTHER_VAT = Pattern.compile("[A-Z0-9]{5,15}");

    public BillingProfile {
        legalName = trim(legalName);
        if (legalName == null || legalName.length() > 200) {
            throw new DomainException("BILLING_PROFILE_INVALID", "A legal name (max 200) is required");
        }
        country = trim(country) == null ? "SA" : country.trim().toUpperCase(Locale.ROOT);
        if (!country.matches("[A-Z]{2}")) {
            throw new DomainException("BILLING_PROFILE_INVALID", "country must be an ISO 3166 alpha-2 code");
        }
        vatNumber = trim(vatNumber) == null ? null : vatNumber.replace(" ", "").toUpperCase(Locale.ROOT);
        if (vatNumber != null && !("SA".equals(country) ? SA_VAT : OTHER_VAT).matcher(vatNumber).matches()) {
            throw new DomainException("BILLING_PROFILE_INVALID", "SA".equals(country)
                    ? "A Saudi VAT number has 15 digits and starts and ends with 3" : "The VAT number is not valid");
        }
        crNumber = trim(crNumber);
        addressLine = trim(addressLine);
        city = trim(city);
        postalCode = trim(postalCode);
        billingEmail = trim(billingEmail);
    }

    public Invoice.Party asParty() {
        return new Invoice.Party(legalName, vatNumber, crNumber, addressLine, city, postalCode, country, billingEmail);
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
