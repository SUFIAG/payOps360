package com.payops.billing.application.service;

import com.payops.billing.domain.Invoice;

/**
 * The seller printed on every invoice (the platform operator's legal entity) and the payment terms.
 * Invoices are only issued once the seller's name and VAT number are configured.
 */
public record InvoiceSettings(Invoice.Party seller, int paymentTermsDays) {

    public boolean sellerConfigured() {
        return seller != null && seller.name() != null && !seller.name().isBlank()
                && seller.vatNumber() != null && !seller.vatNumber().isBlank();
    }
}
