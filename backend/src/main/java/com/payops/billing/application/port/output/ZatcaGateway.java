package com.payops.billing.application.port.output;

import com.payops.billing.domain.ZatcaEnvironment;

import java.util.List;

/** The FATOORA API. Credentials are the CSID token and secret in plain text. */
public interface ZatcaGateway {

    /** @param token binarySecurityToken (base64 of the certificate's base64); @param certificate base64 DER */
    record Csid(String requestId, String token, String secret, String certificate) {
    }

    enum Outcome { ACCEPTED, ACCEPTED_WITH_WARNINGS, REJECTED, CLEARANCE_OFF, RETRY }

    record Result(Outcome outcome, String clearedXml, List<String> warnings, List<String> errors) {
        public Result {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
            errors = errors == null ? List.of() : List.copyOf(errors);
        }
    }

    Csid complianceCsid(ZatcaEnvironment environment, String csr, String otp);

    Result complianceCheck(ZatcaEnvironment environment, String token, String secret, String invoiceHash, String uuid,
                           String xml);

    Csid productionCsid(ZatcaEnvironment environment, String token, String secret, String complianceRequestId);

    /** Standard invoices: ZATCA validates and stamps before the invoice may be shared. */
    Result clear(ZatcaEnvironment environment, String token, String secret, String invoiceHash, String uuid,
                 String xml);

    /** Simplified invoices: reported within 24 hours of issue. */
    Result report(ZatcaEnvironment environment, String token, String secret, String invoiceHash, String uuid,
                  String xml);
}
