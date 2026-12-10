package com.payops.aml.application.service;

import com.payops.aml.domain.GoAmlSettings;
import com.payops.aml.domain.StrSubject;
import com.payops.aml.application.port.input.AmlCaseUseCase.CaseDetail;
import com.payops.aml.domain.AmlAlert;
import com.payops.aml.domain.AmlCase;
import com.payops.aml.domain.MonitoredPayment;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Suspicious transaction report drafts for a case.
 *
 * <ul>
 *     <li>XML: laid out like a UNODC goAML {@code <report>} (report_code STR, one
 *     {@code <transaction>} per payment, the rule hits as {@code <report_indicators>}). It is a
 *     draft to import into or transcribe to the FIU's goAML portal (SAFIU in Saudi Arabia): FIU-specific
 *     codes (reporting entity id, funds and transmode codes, person details) must be completed there.</li>
 *     <li>CSV: one row per transaction, for analysts.</li>
 * </ul>
 */
final class StrDocument {

    private static final DateTimeFormatter GOAML_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
            .withZone(ZoneOffset.UTC);

    private StrDocument() {
    }

    /** Draft without a goAML profile (kept for callers that have none). */
    static byte[] goAmlXml(CaseDetail detail, Instant now) {
        return goAmlXml(detail, now, GoAmlSettings.empty(detail.amlCase().organizationId()), null);
    }

    /**
     * goAML 4 {@code <report>}: reporting entity and person from the profile, one {@code <transaction>}
     * per payment with {@code t_from_my_client} (the customer, as from_person or from_entity when KYC
     * knows them) and {@code t_to}, and the rule hits mapped to the FIU's indicator codes.
     */
    static byte[] goAmlXml(CaseDetail detail, Instant now, GoAmlSettings s, StrSubject subject) {
        AmlCase c = detail.amlCase();
        String local = s.currencyCodeLocal() == null ? "SAR" : s.currencyCodeLocal();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            XMLStreamWriter xml = XMLOutputFactory.newFactory().createXMLStreamWriter(bytes, StandardCharsets.UTF_8.name());
            xml.writeStartDocument(StandardCharsets.UTF_8.name(), "1.0");
            if (!s.profileGaps().isEmpty() || subject == null) {
                xml.writeComment(" DRAFT: the goAML profile or the customer's KYC data is incomplete. Complete it"
                        + " before submission. Times are UTC. ");
            }
            xml.writeStartElement("report");
            leaf(xml, "rentity_id", s.rentityId() == null ? String.valueOf(c.organizationId()) : s.rentityId());
            leaf(xml, "rentity_branch", s.rentityBranch());
            leaf(xml, "submission_code", "E");
            leaf(xml, "report_code", "STR");
            leaf(xml, "entity_reference", c.reference());
            leaf(xml, "submission_date", GOAML_TIME.format(now.truncatedTo(ChronoUnit.SECONDS)));
            leaf(xml, "currency_code_local", local);
            if (s.reportingLastName() != null) {
                xml.writeStartElement("reporting_person");
                leaf(xml, "first_name", s.reportingFirstName());
                leaf(xml, "last_name", s.reportingLastName());
                leaf(xml, "email", s.reportingEmail());
                leaf(xml, "occupation", s.reportingOccupation());
                xml.writeEndElement();
            }
            leaf(xml, "reason", reason(detail));
            leaf(xml, "action", "Case " + c.reference() + " (" + c.status() + "), customer " + c.customerRef()
                    + (c.strReference() == null ? "" : ", STR " + c.strReference()));
            Map<String, List<String>> rulesByPayment = rulesByPayment(detail.alerts());
            for (MonitoredPayment p : detail.transactions()) {
                xml.writeStartElement("transaction");
                leaf(xml, "transactionnumber", p.reference());
                leaf(xml, "internal_ref_number", p.reference());
                leaf(xml, "transaction_location", p.country());
                leaf(xml, "transaction_description", "Payment " + p.status()
                        + (p.method() == null ? "" : " by " + p.method())
                        + (rulesByPayment.containsKey(p.reference())
                        ? "; rules: " + String.join(", ", rulesByPayment.get(p.reference())) : ""));
                leaf(xml, "date_transaction", GOAML_TIME.format(p.createdAt().truncatedTo(ChronoUnit.SECONDS)));
                leaf(xml, "transmode_code", s.transmodeFor(p.method()));
                leaf(xml, "amount_local", money(p.amountSar()));
                xml.writeStartElement("t_from_my_client");
                leaf(xml, "from_funds_code", s.fundsCode());
                leaf(xml, "from_funds_comment", "Customer " + p.customerRef());
                if (!local.equals(p.currency())) {
                    xml.writeStartElement("from_foreign_currency");
                    leaf(xml, "foreign_currency_code", p.currency());
                    leaf(xml, "foreign_amount", money(p.amount()));
                    xml.writeEndElement();
                }
                if (subject != null && subject.business()) {
                    xml.writeStartElement("from_entity");
                    leaf(xml, "name", subject.fullName());
                    leaf(xml, "incorporation_number", subject.registrationNo());
                    leaf(xml, "incorporation_country_code", subject.country());
                    xml.writeEndElement();
                } else if (subject != null) {
                    xml.writeStartElement("from_person");
                    leaf(xml, "first_name", subject.firstName());
                    leaf(xml, "last_name", subject.lastName());
                    leaf(xml, "birthdate", subject.birthDate() == null ? null
                            : subject.birthDate() + "T00:00:00");
                    leaf(xml, "id_number", subject.registrationNo());
                    leaf(xml, "nationality1", subject.country());
                    xml.writeEndElement();
                }
                leaf(xml, "from_country", p.country());
                xml.writeEndElement(); // t_from_my_client
                xml.writeStartElement("t_to");
                leaf(xml, "to_funds_code", s.fundsCode());
                leaf(xml, "to_country", p.country());
                xml.writeEndElement(); // t_to
                xml.writeEndElement(); // transaction
            }
            xml.writeStartElement("report_indicators");
            Set<String> indicators = new java.util.TreeSet<>();
            for (AmlAlert a : detail.alerts()) {
                String code = s.indicatorFor(a.rule().name());
                indicators.add(code == null ? a.rule().name() : code);
            }
            for (String indicator : indicators) {
                leaf(xml, "indicator", indicator);
            }
            xml.writeEndElement();
            xml.writeEndElement(); // report
            xml.writeEndDocument();
            xml.flush();
            xml.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Cannot write the STR document", e);
        }
        return bytes.toByteArray();
    }

    static byte[] csv(CaseDetail detail) {
        StringBuilder sb = new StringBuilder(
                "case_reference,customer_ref,payment_reference,created_at,amount,currency,amount_sar,country,status,"
                        + "screening_status,rules\r\n");
        Map<String, List<String>> rulesByPayment = rulesByPayment(detail.alerts());
        for (MonitoredPayment p : detail.transactions()) {
            sb.append(String.join(",", cell(detail.amlCase().reference()), cell(p.customerRef()), cell(p.reference()),
                    cell(p.createdAt().toString()), cell(money(p.amount())), cell(p.currency()),
                    cell(money(p.amountSar())), cell(p.country()), cell(p.status() == null ? null : p.status().name()),
                    cell(p.screeningStatus() == null ? null : p.screeningStatus().name()),
                    cell(String.join(" ", rulesByPayment.getOrDefault(p.reference(), List.of()))))).append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String reason(CaseDetail detail) {
        Set<String> reasons = new LinkedHashSet<>();
        for (AmlAlert a : detail.alerts()) {
            reasons.add(a.rule().name() + ": " + a.reason());
        }
        String text = String.join("\n", reasons);
        return text.length() > 4000 ? text.substring(0, 4000) : text;
    }

    private static Map<String, List<String>> rulesByPayment(List<AmlAlert> alerts) {
        Map<String, Set<String>> map = new TreeMap<>();
        for (AmlAlert a : alerts) {
            map.computeIfAbsent(a.paymentReference(), k -> new java.util.TreeSet<>()).add(a.rule().name());
            for (String related : a.relatedReferences()) {
                map.computeIfAbsent(related, k -> new java.util.TreeSet<>()).add(a.rule().name());
            }
        }
        Map<String, List<String>> result = new TreeMap<>();
        map.forEach((k, v) -> result.put(k, List.copyOf(v)));
        return result;
    }

    private static void leaf(XMLStreamWriter xml, String name, String value) throws XMLStreamException {
        if (value == null) {
            return;
        }
        xml.writeStartElement(name);
        xml.writeCharacters(value);
        xml.writeEndElement();
    }

    private static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** CSV cell, quoted when needed, with spreadsheet formula injection neutralised. */
    static String cell(String value) {
        if (value == null) {
            return "";
        }
        String v = value;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
            v = "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
