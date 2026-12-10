package com.payops.it;

import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import com.payops.payout.application.port.input.BankRailUseCase;
import com.payops.payout.application.port.input.PayoutProcessingUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Bank host-to-host rail: approved items go out in a pain.001 file and settle from the bank's pain.002. */
@TestPropertySource(properties = {
        "payops.payouts.rail=bank-h2h",
        "payops.payouts.bank.channel=directory",
        "payops.payouts.bank.directory=target/it-bank-h2h",
        "payops.payouts.bank.interval=PT1H"})
class BankRailIT extends IntegrationTestBase {

    private static final Path BASE = Path.of("target/it-bank-h2h");

    @Autowired
    PayoutProcessingUseCase processor;
    @Autowired
    BankRailUseCase rail;
    @Autowired
    JdbcTemplate jdbc;

    private String checker(Tenant tenant) {
        String email = "checker-" + UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(User.register(tenant.organizationId(), email, "IT Checker", passwordHasher.hash(PASSWORD), Role.ADMIN,
                false, clock.instant()));
        return (String) post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}").data().get("accessToken");
    }

    private long beneficiary(Tenant tenant, String name, String iban) {
        Response b = post("/api/v1/payouts/beneficiaries", tenant.token(),
                "{\"name\":\"" + name + "\",\"iban\":\"" + iban + "\"}");
        assertThat(b.status()).as(b.body()).isIn(200, 201);
        return ((Number) b.data().get("id")).longValue();
    }

    @Test
    void itemsGoOutInAPain001AndSettleFromThePain002() throws IOException {
        Tenant tenant = newTenant();
        long paid = beneficiary(tenant, "Acme Supplies", "SA0380000000608010167519");
        long rejected = beneficiary(tenant, "Closed Account Co", "SA4420000001234567891234");
        Response batch = post("/api/v1/payouts/batches", tenant.token(), """
                {"name":"H2H batch","submit":true,"items":[
                 {"beneficiaryId":%d,"amount":"1500.00","currency":"SAR","reference":"INV-1"},
                 {"beneficiaryId":%d,"amount":"250.00","currency":"SAR","reference":"INV-2"}]}""".formatted(paid, rejected));
        assertThat(batch.status()).as(batch.body()).isIn(200, 201);
        long batchId = ((Number) batch.data().get("id")).longValue();
        assertThat(post("/api/v1/payouts/batches/" + batchId + "/approve", checker(tenant), "{}").status()).isEqualTo(200);

        processor.processDue();
        processor.processDue();
        assertThat(jdbc.queryForList("SELECT status FROM payout_items WHERE batch_id = ?", String.class, batchId))
                .containsOnly("SUBMITTED");

        rail.exportFiles();
        String messageId = jdbc.queryForObject("SELECT f.message_id FROM payout_bank_files f JOIN payout_items i "
                + "ON i.bank_file_id = f.id WHERE i.batch_id = ? LIMIT 1", String.class, batchId);
        Path out = BASE.resolve("outbound").resolve(messageId + ".xml");
        assertThat(out).exists();
        String pain001 = Files.readString(out);
        assertThat(pain001).contains("pain.001.001.09", "<MsgId>" + messageId + "</MsgId>");
        List<String> e2e = new ArrayList<>();
        Matcher m = Pattern.compile("<EndToEndId>([^<]+)</EndToEndId>").matcher(pain001);
        while (m.find()) {
            e2e.add(m.group(1));
        }
        assertThat(e2e).hasSize(2);

        // Bank answers: first paid, second rejected (AC04 closed account). An unknown id is ignored.
        String pain002 = """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:pain.002.001.10"><CstmrPmtStsRpt>
                 <GrpHdr><MsgId>BANK-1</MsgId><CreDtTm>2026-12-11T10:00:00</CreDtTm></GrpHdr>
                 <OrgnlGrpInfAndSts><OrgnlMsgId>%s</OrgnlMsgId><OrgnlMsgNmId>pain.001.001.09</OrgnlMsgNmId><GrpSts>PART</GrpSts></OrgnlGrpInfAndSts>
                 <OrgnlPmtInfAndSts><OrgnlPmtInfId>X</OrgnlPmtInfId>
                  <TxInfAndSts><OrgnlEndToEndId>%s</OrgnlEndToEndId><TxSts>ACSC</TxSts><AcctSvcrRef>BNK-REF-1</AcctSvcrRef></TxInfAndSts>
                  <TxInfAndSts><OrgnlEndToEndId>%s</OrgnlEndToEndId><TxSts>RJCT</TxSts><StsRsnInf><Rsn><Cd>AC04</Cd></Rsn><AddtlInf>Account closed</AddtlInf></StsRsnInf></TxInfAndSts>
                  <TxInfAndSts><OrgnlEndToEndId>NOT-OURS-1</OrgnlEndToEndId><TxSts>ACSC</TxSts></TxInfAndSts>
                 </OrgnlPmtInfAndSts>
                </CstmrPmtStsRpt></Document>""".formatted(messageId, e2e.get(0), e2e.get(1));
        Path inbound = BASE.resolve("inbound");
        Files.createDirectories(inbound);
        String reportName = "pain002-" + messageId + ".xml";
        Files.writeString(inbound.resolve(reportName), pain002, StandardCharsets.UTF_8);

        assertThat(rail.importStatusReports()).isGreaterThanOrEqualTo(1);
        assertThat(inbound.resolve(reportName)).doesNotExist();
        assertThat(BASE.resolve("archive").resolve(reportName)).exists();

        Map<String, Object> ok = jdbc.queryForMap("SELECT status, external_id FROM payout_items WHERE end_to_end_id = ?", e2e.get(0));
        assertThat(ok.get("status")).isEqualTo("SUCCEEDED");
        assertThat(ok.get("external_id")).isEqualTo("BNK-REF-1");
        Map<String, Object> ko = jdbc.queryForMap("SELECT status, failure_code FROM payout_items WHERE end_to_end_id = ?", e2e.get(1));
        assertThat(ko.get("status")).isEqualTo("FAILED");
        assertThat(ko.get("failure_code")).isEqualTo("AC04");

        processor.processDue();
        assertThat(jdbc.queryForObject("SELECT status FROM payout_batches WHERE id = ?", String.class, batchId))
                .isEqualTo("PARTIALLY_FAILED");

        // Re-delivery of the same report changes nothing; a malformed upload is refused.
        Files.writeString(inbound.resolve(reportName), pain002, StandardCharsets.UTF_8);
        rail.importStatusReports();
        assertThat(jdbc.queryForObject("SELECT status FROM payout_items WHERE end_to_end_id = ?", String.class, e2e.get(0)))
                .isEqualTo("SUCCEEDED");
        Response bad = upload("/api/v1/payouts/bank-status", tenant.token(), Map.of(), "x.xml", "<not-a-report/>");
        assertThat(bad.status()).isEqualTo(422);
        assertThat(get("/api/v1/payouts/bank-files", tenant.token()).body()).contains(messageId);

        try (Stream<Path> files = Files.list(BASE.resolve("outbound"))) {
            assertThat(files.map(p -> p.getFileName().toString())).noneMatch(n -> n.endsWith(".part"));
        }
    }
}
