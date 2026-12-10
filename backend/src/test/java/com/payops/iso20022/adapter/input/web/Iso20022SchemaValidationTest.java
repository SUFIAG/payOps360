package com.payops.iso20022.adapter.input.web;

import com.payops.iso20022.application.port.input.Iso20022UseCase.StatementReport;
import com.payops.iso20022.application.port.input.Iso20022UseCase.StatusReport;
import com.payops.iso20022.application.port.input.SchemaValidationUseCase;
import com.payops.iso20022.application.port.input.SchemaValidationUseCase.ValidationResult;
import com.payops.iso20022.application.service.SchemaValidator;
import com.payops.iso20022.domain.BankStatement;
import com.payops.iso20022.domain.InvalidIsoMessageException;
import com.payops.iso20022.domain.IsoPayment;
import com.payops.iso20022.domain.TransactionStatus;
import com.payops.payment.domain.PaymentStatus;
import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Every document the writers produce must conform to the official ISO 20022 XSD. */
class Iso20022SchemaValidationTest {

    private static final SchemaValidator VALIDATOR = new SchemaValidator();
    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");
    private static final Instant NOW = Instant.parse("2026-12-07T09:15:30.123Z");

    private static IsoPayment payment(String ref, String merchantRef, String amount, String ccy, PaymentStatus status,
                                      String failure) {
        return new IsoPayment(ref, merchantRef, new BigDecimal(amount), ccy, status, failure,
                Instant.parse("2026-12-01T08:00:00Z"), Instant.parse("2026-12-03T10:00:00Z"));
    }

    private static String pacs002(IsoPayment p) {
        return new String(Pacs002Writer.write(new StatusReport(p, TransactionStatus.of(p.status(), p.failureCode()),
                RIYADH, NOW)), StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void pacs002ValidatesForEveryPaymentStatus(PaymentStatus status) {
        String failure = status == PaymentStatus.FAILED ? "INSUFFICIENT_FUNDS_WITH_A_VERY_LONG_REASON_CODE_TEXT" : null;
        assertValid(SchemaValidationUseCase.PACS_002_001_10, pacs002(payment("PAY-" + status, "ORDER-1", "150.5",
                "SAR", status, failure)));
        assertValid(SchemaValidationUseCase.PACS_002_001_10, pacs002(payment("PAY-" + status, null, "10", "KWD",
                status, failure)));
    }

    @Test
    void camt053ValidatesWithEntriesInSeveralCurrencies() {
        List<IsoPayment> payments = List.of(
                payment("PAY-1", "O-1", "100", "SAR", PaymentStatus.SETTLED, null),
                payment("PAY-2", "", "40", "SAR", PaymentStatus.REFUNDED, null),
                payment("PAY-3", "O-3-WITH-A-REFERENCE-LONGER-THAN-THIRTY-FIVE-CHARACTERS", "25.5", "SAR",
                        PaymentStatus.SETTLED, null),
                payment("PAY-4", "O-4", "9", "USD", PaymentStatus.CHARGEBACK, null),
                payment("PAY-5", "O-5", "1.234", "KWD", PaymentStatus.SETTLED, null));
        List<BankStatement> statements = BankStatement.of(payments, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 7), RIYADH);
        assertValid(SchemaValidationUseCase.CAMT_053_001_08,
                new String(Camt053Writer.write(new StatementReport(42, statements, RIYADH, NOW)), StandardCharsets.UTF_8));
    }

    @Test
    void camt053ValidatesForAnEmptyStatement() {
        BankStatement empty = new BankStatement("SAR", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1), RIYADH,
                List.of());
        assertValid(SchemaValidationUseCase.CAMT_053_001_08,
                new String(Camt053Writer.write(new StatementReport(7, List.of(empty), RIYADH, NOW)), StandardCharsets.UTF_8));
    }

    @Test
    void pain001SchemaIsBundledAndAcceptsACreditTransferInitiation() {
        assertValid(SchemaValidationUseCase.PAIN_001_001_09, """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:pain.001.001.09">
                  <CstmrCdtTrfInitn>
                    <GrpHdr><MsgId>PAIN001-1</MsgId><CreDtTm>2026-12-07T12:00:00+03:00</CreDtTm>
                      <NbOfTxs>1</NbOfTxs><CtrlSum>250.00</CtrlSum><InitgPty><Nm>PayOps360</Nm></InitgPty></GrpHdr>
                    <PmtInf>
                      <PmtInfId>BATCH-1</PmtInfId><PmtMtd>TRF</PmtMtd>
                      <ReqdExctnDt><Dt>2026-12-08</Dt></ReqdExctnDt>
                      <Dbtr><Nm>Merchant</Nm></Dbtr>
                      <DbtrAcct><Id><IBAN>SA0380000000608010167519</IBAN></Id></DbtrAcct>
                      <DbtrAgt><FinInstnId><BICFI>RJHISARI</BICFI></FinInstnId></DbtrAgt>
                      <CdtTrfTxInf>
                        <PmtId><EndToEndId>PO-1</EndToEndId></PmtId>
                        <Amt><InstdAmt Ccy="SAR">250.00</InstdAmt></Amt>
                        <Cdtr><Nm>Supplier</Nm></Cdtr>
                        <CdtrAcct><Id><IBAN>SA4420000001234567891234</IBAN></Id></CdtrAcct>
                      </CdtTrfTxInf>
                    </PmtInf>
                  </CstmrCdtTrfInitn>
                </Document>
                """);
    }

    @Test
    void aBrokenDocumentFails() {
        String xml = pacs002(payment("PAY-1", "O-1", "10", "SAR", PaymentStatus.SETTLED, null))
                .replaceFirst("<MsgId>[^<]*</MsgId>", ""); // GrpHdr/MsgId is mandatory
        ValidationResult result = VALIDATOR.validate(SchemaValidationUseCase.PACS_002_001_10, xml);
        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).isNotEmpty().allMatch(e -> e.startsWith("line "));
        assertThatThrownBy(() -> VALIDATOR.requireValid(SchemaValidationUseCase.PACS_002_001_10, xml))
                .isInstanceOf(InvalidIsoMessageException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("ISO20022_INVALID");
    }

    @Test
    void invalidValuesFail() {
        String xml = pacs002(payment("PAY-1", "O-1", "10", "SAR", PaymentStatus.SETTLED, null))
                .replace("Ccy=\"SAR\"", "Ccy=\"sar\"");
        assertThat(VALIDATOR.validate(SchemaValidationUseCase.PACS_002_001_10, xml).valid()).isFalse();
    }

    @Test
    void aDocumentOfAnotherMessageTypeFails() {
        String xml = pacs002(payment("PAY-1", "O-1", "10", "SAR", PaymentStatus.SETTLED, null));
        assertThat(VALIDATOR.validate(SchemaValidationUseCase.CAMT_053_001_08, xml).valid()).isFalse();
    }

    @Test
    void malformedXmlFails() {
        ValidationResult result = VALIDATOR.validate(SchemaValidationUseCase.PACS_002_001_10, "<Document><unclosed>");
        assertThat(result.valid()).isFalse();
        assertThat(VALIDATOR.validate(SchemaValidationUseCase.PACS_002_001_10, " ").valid()).isFalse();
    }

    @Test
    void doctypeAndExternalEntitiesAreRejected() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE Document [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:pacs.002.001.10"><FIToFIPmtStsRpt>&xxe;</FIToFIPmtStsRpt></Document>
                """;
        ValidationResult result = VALIDATOR.validate(SchemaValidationUseCase.PACS_002_001_10, xxe);
        assertThat(result.valid()).isFalse();
        assertThat(String.join(" ", result.errors())).containsIgnoringCase("DOCTYPE").doesNotContain("root:");
    }

    @Test
    void unknownMessageTypesAreRejected() {
        assertThatThrownBy(() -> VALIDATOR.validate("pacs.008.001.08", "<Document/>"))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).code()).isEqualTo("ISO20022_UNKNOWN_MESSAGE_TYPE");
    }

    @Test
    void schemasAreCompiledOnceAndReused() {
        SchemaValidator validator = new SchemaValidator();
        String xml = pacs002(payment("PAY-1", "O-1", "10", "SAR", PaymentStatus.SETTLED, null));
        for (int i = 0; i < 50; i++) {
            assertThat(validator.validate(SchemaValidationUseCase.PACS_002_001_10, xml).valid()).isTrue();
        }
    }

    private static void assertValid(String type, String xml) {
        ValidationResult result = VALIDATOR.validate(type, xml);
        assertThat(result.errors()).as(xml).isEmpty();
        assertThat(result.valid()).isTrue();
    }
}
