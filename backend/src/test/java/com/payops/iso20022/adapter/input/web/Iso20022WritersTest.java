package com.payops.iso20022.adapter.input.web;

import com.payops.iso20022.application.port.input.Iso20022UseCase.StatementReport;
import com.payops.iso20022.application.port.input.Iso20022UseCase.StatusReport;
import com.payops.iso20022.domain.BankStatement;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.iso20022.domain.TransactionStatus;
import com.payops.payment.domain.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Iterator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Iso20022WritersTest {

    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");
    private static final Instant NOW = Instant.parse("2026-12-07T09:15:30.123Z");

    private static IsoPayment payment(String ref, String merchantRef, String amount, String ccy, PaymentStatus status,
                                      String failure, String changedAt) {
        return new IsoPayment(ref, merchantRef, new BigDecimal(amount), ccy, status, failure,
                Instant.parse("2026-12-01T08:00:00Z"), Instant.parse(changedAt));
    }

    @Test
    void pacs002ReportsASettledPayment() throws Exception {
        IsoPayment p = payment("PAY-ABC123", "ORDER-1", "150.5", "SAR", PaymentStatus.SETTLED, null,
                "2026-12-06T21:30:00Z");
        Doc doc = parse(Pacs002Writer.write(new StatusReport(p, TransactionStatus.of(p.status(), null), RIYADH, NOW)),
                Pacs002Writer.NAMESPACE);

        assertThat(doc.root()).isEqualTo("Document");
        assertThat(doc.text("/d:Document/d:FIToFIPmtStsRpt/d:GrpHdr/d:MsgId")).startsWith("PACS002-").hasSizeLessThanOrEqualTo(35);
        assertThat(doc.text("//d:GrpHdr/d:CreDtTm")).isEqualTo("2026-12-07T12:15:30+03:00");
        assertThat(doc.text("//d:OrgnlGrpInfAndSts/d:OrgnlMsgId")).isEqualTo("PAY-ABC123");
        assertThat(doc.text("//d:TxInfAndSts/d:OrgnlEndToEndId")).isEqualTo("ORDER-1");
        assertThat(doc.text("//d:TxInfAndSts/d:OrgnlTxId")).isEqualTo("PAY-ABC123");
        assertThat(doc.text("//d:TxInfAndSts/d:TxSts")).isEqualTo("ACSC");
        assertThat(doc.text("//d:TxInfAndSts/d:AccptncDtTm")).isEqualTo("2026-12-07T00:30:00+03:00");
        assertThat(doc.text("//d:OrgnlTxRef/d:IntrBkSttlmAmt")).isEqualTo("150.50");
        assertThat(doc.text("//d:OrgnlTxRef/d:IntrBkSttlmAmt/@Ccy")).isEqualTo("SAR");
        assertThat(doc.count("//d:StsRsnInf")).isZero();
    }

    @Test
    void pacs002RejectionCarriesTheFailureCode() throws Exception {
        IsoPayment p = payment("PAY-F1", null, "10", "KWD", PaymentStatus.FAILED, "INSUFFICIENT_FUNDS",
                "2026-12-06T21:30:00Z");
        Doc doc = parse(Pacs002Writer.write(new StatusReport(p, TransactionStatus.of(p.status(), p.failureCode()),
                ZoneId.of("UTC"), NOW)), Pacs002Writer.NAMESPACE);

        assertThat(doc.text("//d:TxSts")).isEqualTo("RJCT");
        assertThat(doc.text("//d:StsRsnInf/d:Rsn/d:Prtry")).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(doc.text("//d:OrgnlEndToEndId")).isEqualTo("NOTPROVIDED");
        assertThat(doc.count("//d:AccptncDtTm")).isZero();
        assertThat(doc.text("//d:IntrBkSttlmAmt")).isEqualTo("10.000"); // KWD has three decimals
    }

    @Test
    void pacs002RefundKeepsAcscWithAdditionalInfo() throws Exception {
        IsoPayment p = payment("PAY-R1", "O-9", "20", "USD", PaymentStatus.REFUNDED, null, "2026-12-06T10:00:00Z");
        Doc doc = parse(Pacs002Writer.write(new StatusReport(p, TransactionStatus.of(p.status(), null), RIYADH, NOW)),
                Pacs002Writer.NAMESPACE);

        assertThat(doc.text("//d:TxSts")).isEqualTo("ACSC");
        assertThat(doc.text("//d:StsRsnInf/d:AddtlInf")).isEqualTo("REFUNDED");
        assertThat(doc.count("//d:StsRsnInf/d:Rsn")).isZero();
    }

    @Test
    void camt053HasOneStatementPerCurrencyWithEntriesAndTotals() throws Exception {
        List<IsoPayment> payments = List.of(
                payment("PAY-1", "O-1", "100", "SAR", PaymentStatus.SETTLED, null, "2026-12-01T22:00:00Z"),
                payment("PAY-2", "O-2", "40", "SAR", PaymentStatus.REFUNDED, null, "2026-12-02T10:00:00Z"),
                payment("PAY-3", "O-3", "25.5", "SAR", PaymentStatus.SETTLED, null, "2026-12-03T10:00:00Z"),
                payment("PAY-4", "O-4", "9", "USD", PaymentStatus.CHARGEBACK, null, "2026-12-03T10:00:00Z"),
                payment("PAY-5", "O-5", "999", "USD", PaymentStatus.FAILED, "X", "2026-12-03T10:00:00Z"));
        List<BankStatement> statements = BankStatement.of(payments, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 7), RIYADH);
        Doc doc = parse(Camt053Writer.write(new StatementReport(42, statements, RIYADH, NOW)), Camt053Writer.NAMESPACE);

        assertThat(doc.count("/d:Document/d:BkToCstmrStmt/d:Stmt")).isEqualTo(2);
        String sar = "//d:Stmt[d:Acct/d:Ccy='SAR']";
        assertThat(doc.text(sar + "/d:Acct/d:Id/d:Othr/d:Id")).isEqualTo("PAYOPS360-42-SAR");
        assertThat(doc.text(sar + "/d:FrToDt/d:FrDtTm")).isEqualTo("2026-12-01T00:00:00+03:00");
        assertThat(doc.text(sar + "/d:FrToDt/d:ToDtTm")).isEqualTo("2026-12-07T23:59:59+03:00");
        assertThat(doc.count(sar + "/d:Ntry")).isEqualTo(3);
        assertThat(doc.text(sar + "/d:TxsSummry/d:TtlNtries/d:NbOfNtries")).isEqualTo("3");
        assertThat(doc.text(sar + "/d:TxsSummry/d:TtlNtries/d:Sum")).isEqualTo("165.50");
        assertThat(doc.text(sar + "/d:TxsSummry/d:TtlNtries/d:TtlNetNtry/d:Amt")).isEqualTo("85.50");
        assertThat(doc.text(sar + "/d:TxsSummry/d:TtlNtries/d:TtlNetNtry/d:CdtDbtInd")).isEqualTo("CRDT");
        assertThat(doc.text(sar + "/d:TxsSummry/d:TtlCdtNtries/d:NbOfNtries")).isEqualTo("2");
        assertThat(doc.text(sar + "/d:TxsSummry/d:TtlDbtNtries/d:Sum")).isEqualTo("40.00");
        assertThat(doc.text(sar + "/d:Bal/d:Amt/@Ccy")).isEqualTo("SAR");

        String first = sar + "/d:Ntry[1]";
        assertThat(doc.text(first + "/d:Amt")).isEqualTo("100.00");
        assertThat(doc.text(first + "/d:CdtDbtInd")).isEqualTo("CRDT");
        assertThat(doc.text(first + "/d:Sts/d:Cd")).isEqualTo("BOOK");
        assertThat(doc.text(first + "/d:BookgDt/d:Dt")).isEqualTo("2026-12-02"); // 22:00Z is the next day in Riyadh
        assertThat(doc.text(first + "/d:NtryDtls/d:TxDtls/d:Refs/d:EndToEndId")).isEqualTo("O-1");
        assertThat(doc.text(first + "/d:NtryDtls/d:TxDtls/d:Refs/d:TxId")).isEqualTo("PAY-1");

        String refund = sar + "/d:Ntry[d:NtryDtls/d:TxDtls/d:Refs/d:TxId='PAY-2']";
        assertThat(doc.text(refund + "/d:CdtDbtInd")).isEqualTo("DBIT");
        assertThat(doc.text(refund + "/d:AddtlNtryInf")).isEqualTo("REFUND");

        String usd = "//d:Stmt[d:Acct/d:Ccy='USD']";
        assertThat(doc.count(usd + "/d:Ntry")).isEqualTo(1); // the failed payment is not booked
        assertThat(doc.text(usd + "/d:TxsSummry/d:TtlNtries/d:TtlNetNtry/d:CdtDbtInd")).isEqualTo("DBIT");
        assertThat(doc.text(usd + "/d:Ntry/d:AddtlNtryInf")).isEqualTo("CHARGEBACK");
    }

    // ------------------------------------------------------------------ helpers

    private static Doc parse(byte[] xml, String namespace) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        assertThat(document.getDocumentElement().getNamespaceURI()).isEqualTo(namespace);
        XPath xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(new NamespaceContext() {
            @Override
            public String getNamespaceURI(String prefix) {
                return "d".equals(prefix) ? namespace : XMLConstants.NULL_NS_URI;
            }

            @Override
            public String getPrefix(String uri) {
                return null;
            }

            @Override
            public Iterator<String> getPrefixes(String uri) {
                return null;
            }
        });
        return new Doc(document, xpath);
    }

    private record Doc(Document document, XPath xpath) {
        String root() {
            return document.getDocumentElement().getLocalName();
        }

        String text(String expression) throws Exception {
            return (String) xpath.evaluate(expression, document, XPathConstants.STRING);
        }

        int count(String expression) throws Exception {
            return ((Double) xpath.evaluate("count(" + expression + ")", document, XPathConstants.NUMBER)).intValue();
        }
    }
}
