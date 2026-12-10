package com.payops.payout.adapter.input.web;

import com.payops.payout.application.port.input.PayoutBatchUseCase.ExportData;
import com.payops.payout.domain.PayoutItem;
import com.payops.payout.domain.PayoutSettings;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Writes a payout batch as an ISO 20022 pain.001.001.09 Customer Credit Transfer Initiation:
 * one payment information block (PmtInf) per currency, one CdtTrfTxInf per item. Elements are
 * written in schema order. Without a configured debtor IBAN/BIC the debtor account and agent
 * carry {@code NOTPROVIDED}, which banks replace when the file is uploaded under an account.
 */
public final class Pain001Writer {

    static final String NAMESPACE = "urn:iso:std:iso:20022:tech:xsd:pain.001.001.09";
    static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");
    private static final DateTimeFormatter MSG_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final String NOT_PROVIDED = "NOTPROVIDED";

    private Pain001Writer() {
    }

    static byte[] write(ExportData data, Instant now) {
        return write(data, now, messageId(data, now));
    }

    public static String messageId(ExportData data, Instant now) {
        return data.batch().reference() + "-" + MSG_TIME.format(now.atZone(RIYADH));
    }

    /** @param messageId GrpHdr/MsgId; the bank quotes it back in its pain.002 (OrgnlMsgId). */
    public static byte[] write(ExportData data, Instant now, String messageId) {
        List<PayoutItem> items = data.items();
        PayoutSettings settings = data.settings();
        Map<String, List<PayoutItem>> byCurrency = items.stream()
                .collect(Collectors.groupingBy(PayoutItem::currency, TreeMap::new, Collectors.toList()));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(bytes,
                    StandardCharsets.UTF_8.name());
            Writer w = new Writer(xml);
            xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
            xml.setDefaultNamespace(NAMESPACE);
            xml.writeStartElement(NAMESPACE, "Document");
            xml.writeDefaultNamespace(NAMESPACE);
            w.start("CstmrCdtTrfInitn");

            w.start("GrpHdr");
            w.leaf("MsgId", messageId);
            w.leaf("CreDtTm", now.truncatedTo(ChronoUnit.SECONDS).atZone(RIYADH).toOffsetDateTime().toString());
            w.leaf("NbOfTxs", String.valueOf(items.size()));
            w.leaf("CtrlSum", controlSum(items));
            w.start("InitgPty").leaf("Nm", max(data.initiatingParty(), 140)).end();
            w.end();

            LocalDate executionDate = LocalDate.ofInstant(now, RIYADH);
            for (Map.Entry<String, List<PayoutItem>> group : byCurrency.entrySet()) {
                List<PayoutItem> txs = group.getValue();
                w.start("PmtInf");
                w.leaf("PmtInfId", data.batch().reference() + "-" + group.getKey());
                w.leaf("PmtMtd", "TRF");
                w.leaf("BtchBookg", "true");
                w.leaf("NbOfTxs", String.valueOf(txs.size()));
                w.leaf("CtrlSum", controlSum(txs));
                w.start("ReqdExctnDt").leaf("Dt", executionDate.toString()).end();
                w.start("Dbtr").leaf("Nm", max(data.initiatingParty(), 140)).end();
                w.start("DbtrAcct").start("Id");
                if (settings.debtorIban() != null) {
                    w.leaf("IBAN", settings.debtorIban());
                } else {
                    w.start("Othr").leaf("Id", NOT_PROVIDED).end();
                }
                w.end().end();
                w.start("DbtrAgt").start("FinInstnId");
                if (settings.debtorBic() != null) {
                    w.leaf("BICFI", settings.debtorBic());
                } else {
                    w.start("Othr").leaf("Id", NOT_PROVIDED).end();
                }
                w.end().end();
                w.leaf("ChrgBr", "SLEV");
                for (PayoutItem item : txs) {
                    w.start("CdtTrfTxInf");
                    w.start("PmtId").leaf("InstrId", item.endToEndId()).leaf("EndToEndId", item.endToEndId()).end();
                    w.start("Amt").amount("InstdAmt", item.amount(), item.currency()).end();
                    w.start("Cdtr").leaf("Nm", max(item.beneficiaryName(), 140))
                            .leaf("CtryOfRes", item.country()).end();
                    w.start("CdtrAcct").start("Id").leaf("IBAN", item.iban()).end().end();
                    if (item.remittance() != null) {
                        w.start("RmtInf").leaf("Ustrd", max(item.remittance(), 140)).end();
                    }
                    w.end();
                }
                w.end();
            }

            w.end(); // CstmrCdtTrfInitn
            xml.writeEndElement(); // Document
            xml.writeEndDocument();
            xml.flush();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    static String controlSum(List<PayoutItem> items) {
        BigDecimal sum = items.stream().map(i -> decimal(i.amount(), i.currency()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.toPlainString();
    }

    static BigDecimal decimal(BigDecimal amount, String currency) {
        int digits;
        try {
            digits = Math.max(Currency.getInstance(currency).getDefaultFractionDigits(), 0);
        } catch (IllegalArgumentException e) {
            digits = 2;
        }
        return amount.setScale(digits, RoundingMode.HALF_UP);
    }

    private static String max(String value, int length) {
        return value == null ? null : value.length() > length ? value.substring(0, length) : value;
    }

    /** Fluent wrapper so the element tree reads like the message. */
    private record Writer(XMLStreamWriter xml) {

        Writer start(String name) throws XMLStreamException {
            xml.writeStartElement(name);
            return this;
        }

        Writer end() throws XMLStreamException {
            xml.writeEndElement();
            return this;
        }

        Writer leaf(String name, String text) throws XMLStreamException {
            if (text == null) {
                return this;
            }
            xml.writeStartElement(name);
            xml.writeCharacters(text);
            xml.writeEndElement();
            return this;
        }

        Writer amount(String name, BigDecimal amount, String currency) throws XMLStreamException {
            xml.writeStartElement(name);
            xml.writeAttribute("Ccy", currency);
            xml.writeCharacters(decimal(amount, currency).toPlainString());
            xml.writeEndElement();
            return this;
        }
    }
}
