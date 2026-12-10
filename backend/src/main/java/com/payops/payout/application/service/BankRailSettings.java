package com.payops.payout.application.service;

import java.util.Set;

/**
 * @param successStatuses pain.002 transaction statuses that count as paid (for example ACSC, ACCC, ACSP;
 *                        banks differ in how far they report)
 */
public record BankRailSettings(Set<String> successStatuses) {
}
