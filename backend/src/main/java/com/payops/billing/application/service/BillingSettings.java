package com.payops.billing.application.service;

/**
 * @param defaultPlan plan of an organisation that has no subscription row (new sign-ups)
 */
public record BillingSettings(String defaultPlan) {
}
