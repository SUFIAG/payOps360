package com.payops.billing.application.service;

import com.payops.billing.domain.ZatcaInvoice;

/** @param enabled sign and submit invoices once the EGS unit is onboarded */
public record ZatcaSettings(boolean enabled, ZatcaInvoice.SellerAddress sellerAddress, String branchName,
                            String industry) {
}
