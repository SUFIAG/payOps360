package com.payops.iso20022.adapter.input.web;

import com.payops.iso20022.application.port.input.Iso20022UseCase.StatusReport;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.iso20022.domain.TransactionStatus;

/**
 * pacs.002.001.10 FIToFIPaymentStatusReport for one payment.
 */
final class Pacs002Writer {

    static final String NAMESPACE = "urn:iso:std:iso:20022:tech:xsd:pacs.002.001.10";
    /** Name of the original "message": PayOps360 payments are ingested over its own API. */
    static final String ORIGINAL_MESSAGE_NAME = "PAYOPS360.PAYMENT";

    private Pacs002Writer() {
    }

    static byte[] write(StatusReport report) {
        IsoPayment p = report.payment();
        TransactionStatus status = report.status();
        try (IsoXml xml = new IsoXml(NAMESPACE)) {
            xml.start("FIToFIPmtStsRpt");
            xml.start("GrpHdr")
                    .leaf("MsgId", IsoXml.messageId("PACS002", report.generatedAt()))
                    .leaf("CreDtTm", IsoXml.dateTime(report.generatedAt(), report.zone()))
                    .end();
            xml.start("OrgnlGrpInfAndSts")
                    .leaf("OrgnlMsgId", IsoXml.max35(p.reference()))
                    .leaf("OrgnlMsgNmId", ORIGINAL_MESSAGE_NAME)
                    .end();
            xml.start("TxInfAndSts")
                    .leaf("OrgnlEndToEndId", IsoXml.max35(p.merchantReference() == null || p.merchantReference().isBlank()
                            ? "NOTPROVIDED" : p.merchantReference()))
                    .leaf("OrgnlTxId", IsoXml.max35(p.reference()))
                    .leaf("TxSts", status.code());
            if (status.reason() != null || status.additionalInfo() != null) {
                xml.start("StsRsnInf");
                if (status.reason() != null) {
                    xml.start("Rsn").leaf("Prtry", IsoXml.max35(status.reason())).end();
                }
                xml.leaf("AddtlInf", status.additionalInfo());
                xml.end();
            }
            if (status.accepted() && p.statusChangedAt() != null) {
                xml.leaf("AccptncDtTm", IsoXml.dateTime(p.statusChangedAt(), report.zone()));
            }
            xml.start("OrgnlTxRef").amount("IntrBkSttlmAmt", p.amount(), p.currency()).end();
            xml.end(); // TxInfAndSts
            xml.end(); // FIToFIPmtStsRpt
            return xml.finish();
        }
    }
}
