package com.payops.billing.adapter.config;

import com.payops.billing.application.service.InvoiceSettings;
import com.payops.billing.domain.Invoice;

import com.payops.billing.application.service.BillingSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class BillingConfig {

    @Bean
    BillingSettings billingSettings(@Value("${payops.billing.default-plan:STARTER}") String defaultPlan) {
        return new BillingSettings(defaultPlan);
    }

    @Bean
    InvoiceSettings invoiceSettings(@Value("${payops.billing.seller.name:}") String name,
                                    @Value("${payops.billing.seller.vat-number:}") String vatNumber,
                                    @Value("${payops.billing.seller.cr-number:}") String crNumber,
                                    @Value("${payops.billing.seller.address:}") String address,
                                    @Value("${payops.billing.seller.city:}") String city,
                                    @Value("${payops.billing.seller.postal-code:}") String postalCode,
                                    @Value("${payops.billing.seller.country:SA}") String country,
                                    @Value("${payops.billing.seller.email:}") String email,
                                    @Value("${payops.billing.payment-terms-days:14}") int paymentTermsDays) {
        return new InvoiceSettings(new Invoice.Party(blank(name), blank(vatNumber), blank(crNumber), blank(address),
                blank(city), blank(postalCode), blank(country), blank(email)), paymentTermsDays);
    }

    @Bean
    com.payops.billing.application.service.ZatcaSettings zatcaSettings(ZatcaProperties p) {
        return new com.payops.billing.application.service.ZatcaSettings(p.enabled(),
                new com.payops.billing.domain.ZatcaInvoice.SellerAddress(blank(p.sellerStreet()),
                        blank(p.sellerBuildingNumber()), blank(p.sellerDistrict())), p.branchName(), p.industry());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
