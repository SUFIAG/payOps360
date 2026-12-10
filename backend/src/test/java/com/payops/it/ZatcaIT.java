package com.payops.it;

import com.payops.billing.application.port.input.InvoiceIssuanceUseCase;
import com.payops.billing.application.port.input.ZatcaUseCase;
import com.payops.identity.domain.Organization;
import com.payops.identity.domain.Role;
import com.payops.identity.domain.User;
import com.sun.net.httpserver.HttpServer;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ZATCA phase 2 against a stub FATOORA API that checks every document's ECDSA signature with the
 * public key of the certificate it issued: onboarding (6 compliance documents), then signing in
 * chain order, clearance of a standard invoice and reporting of its credit note.
 */
class ZatcaIT extends IntegrationTestBase {

    private static final String OPERATOR_SLUG = "it-platform-operator";
    private static final List<String> calls = new CopyOnWriteArrayList<>();
    private static final List<String> badSignatures = new CopyOnWriteArrayList<>();
    private static final HttpServer server;
    private static final String token;

    static {
        try {
            BouncyCastleProvider bc = new BouncyCastleProvider();
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC", bc);
            g.initialize(new ECGenParameterSpec("secp256k1"));
            KeyPair ca = g.generateKeyPair();
            KeyPair egs = g.generateKeyPair();
            // The stub cannot know the EGS key from the CSR here, so it signs a certificate per CSR on request.
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            String[] issued = new String[1];
            server.createContext("/", ex -> {
                String path = ex.getRequestURI().getPath();
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                calls.add(path);
                String reply;
                try {
                    if (path.endsWith("/compliance") || path.endsWith("/production/csids")) {
                        if (path.endsWith("/compliance")) {
                            String csrPem = new String(Base64.getDecoder().decode(field(body, "csr")), StandardCharsets.US_ASCII);
                            var csr = new org.bouncycastle.pkcs.PKCS10CertificationRequest(Base64.getDecoder().decode(
                                    csrPem.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "")));
                            var key = new org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequest(csr).setProvider(bc).getPublicKey();
                            X509Certificate cert = new JcaX509CertificateConverter().setProvider(bc).getCertificate(
                                    new JcaX509v3CertificateBuilder(new X500Name("CN=IT-SubCA, DC=extgazt, DC=gov, DC=local"),
                                            BigInteger.valueOf(System.nanoTime()), new Date(), new Date(System.currentTimeMillis() + 86_400_000L * 365),
                                            csr.getSubject(), key)
                                            .build(new JcaContentSignerBuilder("SHA256withECDSA").setProvider(bc).build(ca.getPrivate())));
                            issued[0] = Base64.getEncoder().encodeToString(cert.getEncoded());
                        }
                        String t = Base64.getEncoder().encodeToString(issued[0].getBytes(StandardCharsets.US_ASCII));
                        reply = "{\"requestID\":1234567890123,\"binarySecurityToken\":\"" + t + "\",\"secret\":\"s3cr3t\"}";
                    } else {
                        String xml = new String(Base64.getDecoder().decode(field(body, "invoice")), StandardCharsets.UTF_8);
                        if (!signatureValid(xml, issued[0], bc)) {
                            badSignatures.add(path);
                        }
                        reply = path.contains("clearance")
                                ? "{\"clearanceStatus\":\"CLEARED\",\"clearedInvoice\":\"" + Base64.getEncoder().encodeToString(
                                xml.replace("</Invoice>", "<!-- stamped by ZATCA stub --></Invoice>").getBytes(StandardCharsets.UTF_8))
                                + "\",\"validationResults\":{\"status\":\"PASS\",\"warningMessages\":[],\"errorMessages\":[]}}"
                                : "{\"reportingStatus\":\"REPORTED\",\"validationResults\":{\"status\":\"PASS\",\"warningMessages\":[],\"errorMessages\":[]}}";
                    }
                } catch (Exception e) {
                    reply = "{\"errors\":[\"" + e.getClass().getSimpleName() + "\"]}";
                    byte[] out = reply.getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(400, out.length);
                    try (OutputStream os = ex.getResponseBody()) { os.write(out); }
                    return;
                }
                byte[] out = reply.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(out); }
            });
            server.start();
            token = egs.toString();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private static boolean signatureValid(String xml, String certB64, BouncyCastleProvider bc) throws Exception {
        String digest = first(xml, "<ds:DigestValue>([^<]+)</ds:DigestValue>");
        String sig = first(xml, "<ds:SignatureValue>([^<]+)</ds:SignatureValue>");
        X509Certificate cert = (X509Certificate) java.security.cert.CertificateFactory.getInstance("X.509", bc)
                .generateCertificate(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(certB64)));
        Signature v = Signature.getInstance("SHA256withECDSA", bc);
        v.initVerify(cert.getPublicKey());
        v.update(Base64.getDecoder().decode(digest));
        return v.verify(Base64.getDecoder().decode(sig)) && xml.contains("<cbc:ID>PIH</cbc:ID>");
    }

    private static String first(String s, String regex) {
        Matcher m = Pattern.compile(regex).matcher(s);
        return m.find() ? m.group(1) : "";
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    @DynamicPropertySource
    static void zatca(DynamicPropertyRegistry r) {
        r.add("payops.zatca.enabled", () -> "true");
        r.add("payops.zatca.sandbox-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
        r.add("payops.zatca.seller-building-number", () -> "1234");
        r.add("payops.zatca.seller-district", () -> "Al Olaya");
        r.add("payops.zatca.interval", () -> "PT1H");
    }

    @Autowired
    InvoiceIssuanceUseCase issuance;
    @Autowired
    ZatcaUseCase zatca;
    @Autowired
    JdbcTemplate jdbc;

    private String operatorToken() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM organizations WHERE slug = ?", Long.class, OPERATOR_SLUG);
        long org = ids.isEmpty() ? organizations.save(new Organization(null, UUID.randomUUID(), "IT Platform Operator",
                OPERATOR_SLUG, false, false, "SAR")).id() : ids.get(0);
        String email = "operator-" + UUID.randomUUID().toString().substring(0, 8) + "@it.payops.test";
        users.save(User.register(org, email, "IT Operator", passwordHasher.hash(PASSWORD), Role.ADMIN, false,
                clock.instant()));
        return (String) post("/api/v1/auth/login", null,
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}").data().get("accessToken");
    }

    @SuppressWarnings("unchecked")
    @Test
    void onboardsSignsInChainOrderClearsAndReports() {
        String operator = operatorToken();
        assertThat(post("/api/v1/billing/operator/zatca/onboard", operator,
                "{\"environment\":\"SANDBOX\",\"otp\":\"12\"}").status()).isEqualTo(422);
        Response onboard = post("/api/v1/billing/operator/zatca/onboard", operator,
                "{\"environment\":\"SANDBOX\",\"otp\":\"123456\"}");
        assertThat(onboard.status()).as(onboard.body()).isEqualTo(200);
        assertThat(onboard.data().get("onboarded")).isEqualTo(true);
        assertThat(calls.stream().filter(c -> c.endsWith("/compliance/invoices")).count()).isEqualTo(6);
        assertThat(badSignatures).isEmpty();
        long icvBefore = ((Number) onboard.data().get("icv")).longValue();

        Tenant tenant = newTenant();
        put("/api/v1/billing/profile", tenant.token(), """
                {"legalName":"Buyer Trading Co","vatNumber":"300000000000003","crNumber":"1010101010",
                 "addressLine":"Olaya St","city":"Riyadh","postalCode":"12211","country":"SA"}""");
        jdbc.update("""
                INSERT INTO billing_statements (organization_id, period_month, plan_code, currency, payments, ai_tokens,
                       seats, subtotal_halalas, vat_halalas, total_halalas, lines)
                VALUES (?, DATE '2026-11-01', 'GROWTH', 'SAR', 1200, 0, 3, 100000, 15000, 115000,
                        '[{"code":"PLAN_FEE","quantity":1,"unitPriceMinor":100000,"amountMinor":100000}]'::jsonb)
                """, tenant.organizationId());
        issuance.issuePending();
        long invoiceId = jdbc.queryForObject("SELECT id FROM invoices WHERE organization_id = ? AND kind = 'INVOICE'",
                Long.class, tenant.organizationId());
        assertThat(post("/api/v1/billing/operator/invoices/" + invoiceId + "/void", operator,
                "{\"reason\":\"Wrong plan\"}").status()).isEqualTo(200);

        zatca.signPending();
        zatca.submitDue();
        assertThat(badSignatures).isEmpty();

        List<Map<String, Object>> docs = jdbc.queryForList("SELECT z.icv, z.previous_hash, z.invoice_hash, z.status, "
                + "z.cleared_xml IS NOT NULL AS cleared, i.kind FROM invoice_zatca z JOIN invoices i ON i.id = z.invoice_id "
                + "WHERE z.organization_id = ? ORDER BY z.icv", tenant.organizationId());
        assertThat(docs).hasSize(2);
        assertThat(((Number) docs.get(0).get("icv")).longValue()).isGreaterThan(icvBefore);
        assertThat(docs.get(0).get("status")).isEqualTo("CLEARED");
        assertThat(docs.get(0).get("cleared")).isEqualTo(true);
        assertThat(docs.get(1).get("kind")).isEqualTo("CREDIT_NOTE");
        assertThat(docs.get(1).get("status")).isEqualTo("CLEARED");
        assertThat(docs.get(1).get("previous_hash")).isEqualTo(docs.get(0).get("invoice_hash"));

        Response doc = get("/api/v1/billing/invoices/" + invoiceId + "/zatca", tenant.token());
        assertThat(doc.status()).isEqualTo(200);
        assertThat((String) doc.data().get("qrTlv")).isNotBlank();
        Response xml = get("/api/v1/billing/invoices/" + invoiceId + "/zatca/xml", tenant.token());
        assertThat(xml.body()).contains("stamped by ZATCA stub", "<cbc:ProfileID>reporting:1.0</cbc:ProfileID>");
        assertThat(get("/api/v1/billing/operator/zatca", tenant.token()).status()).isGreaterThanOrEqualTo(400);
        assertThat(token).isNotNull();
    }
}
