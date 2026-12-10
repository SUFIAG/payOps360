package com.payops.iso20022.adapter.input.web;

import com.payops.iso20022.application.port.input.Iso20022UseCase.StatementReport;
import com.payops.iso20022.domain.BankStatement;

import java.math.BigDecimal;
import java.time.ZoneId;

/**
 * camt.053.001.08 BankToCustomerStatement: one {@code Stmt} per currency. The "account" is
 * the organisation's PayOps360 settlement position in that currency; no opening or closing
 * balance is known, so the only balance reported is the period's net movement (proprietary
 * type {@code PERIOD_NET}).
 */
final class Camt053Writer {

    static final String NAMESPACE = "urn:iso:std:iso:20022:tech:xsd:camt.053.001.08";

    private Camt053Writer() {
    }

    static byte[] write(StatementReport report) {
        ZoneId zone = report.zone();
        String msgId = IsoXml.messageId("CAMT053", report.generatedAt());
        String created = IsoXml.dateTime(report.generatedAt(), zone);
        try (IsoXml xml = new IsoXml(NAMESPACE)) {
            xml.start("BkToCstmrStmt");
            xml.start("GrpHdr").leaf("MsgId", msgId).leaf("CreDtTm", created).end();
            for (BankStatement s : report.statements()) {
                String ccy = s.currency();
                BigDecimal net = s.net();
                String netIndicator = net.signum() < 0 ? "DBIT" : "CRDT";
                xml.start("Stmt")
                        .leaf("Id", IsoXml.max35(msgId + "-" + ccy))
                        .leaf("CreDtTm", created);
                xml.start("FrToDt")
                        .leaf("FrDtTm", IsoXml.dateTime(s.from().atStartOfDay(zone).toInstant(), zone))
                        .leaf("ToDtTm", IsoXml.dateTime(s.to().plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1), zone))
                        .end();
                xml.start("Acct")
                        .start("Id").start("Othr")
                        .leaf("Id", IsoXml.max35("PAYOPS360-" + report.organizationId() + "-" + ccy))
                        .end().end()
                        .leaf("Ccy", ccy)
                        .end();
                xml.start("Bal")
                        .start("Tp").start("CdOrPrtry").leaf("Prtry", "PERIOD_NET").end().end()
                        .amount("Amt", net.abs(), ccy)
                        .leaf("CdtDbtInd", netIndicator)
                        .start("Dt").leaf("Dt", s.to().toString()).end()
                        .end();
                xml.start("TxsSummry");
                xml.start("TtlNtries")
                        .leaf("NbOfNtries", String.valueOf(s.entries().size()))
                        .leaf("Sum", IsoXml.decimal(s.creditSum().add(s.debitSum()), ccy))
                        .start("TtlNetNtry")
                        .leaf("Amt", IsoXml.decimal(net.abs(), ccy))
                        .leaf("CdtDbtInd", netIndicator)
                        .end()
                        .end();
                xml.start("TtlCdtNtries")
                        .leaf("NbOfNtries", String.valueOf(s.creditCount()))
                        .leaf("Sum", IsoXml.decimal(s.creditSum(), ccy))
                        .end();
                xml.start("TtlDbtNtries")
                        .leaf("NbOfNtries", String.valueOf(s.debitCount()))
                        .leaf("Sum", IsoXml.decimal(s.debitSum(), ccy))
                        .end();
                xml.end(); // TxsSummry
                for (BankStatement.Entry e : s.entries()) {
                    xml.start("Ntry")
                            .amount("Amt", e.amount(), e.currency())
                            .leaf("CdtDbtInd", e.credit() ? "CRDT" : "DBIT")
                            .start("Sts").leaf("Cd", "BOOK").end()
                            .start("BookgDt").leaf("Dt", e.bookingDate().toString()).end()
                            .start("BkTxCd").start("Prtry").leaf("Cd", e.status().name()).leaf("Issr", "PAYOPS360").end().end()
                            .start("NtryDtls").start("TxDtls").start("Refs")
                            .leaf("EndToEndId", IsoXml.max35(e.endToEndId()))
                            .leaf("TxId", IsoXml.max35(e.transactionId()))
                            .end().end().end()
                            .leaf("AddtlNtryInf", e.additionalInfo())
                            .end();
                }
                xml.end(); // Stmt
            }
            xml.end(); // BkToCstmrStmt
            return xml.finish();
        }
    }
}
