package com.payops.identity.adapter.output.saml;

import com.payops.identity.application.port.output.SamlProtocol;
import com.payops.identity.domain.SsoLoginException;
import com.payops.shared.domain.DomainException;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.zip.InflaterInputStream;
import java.util.zip.Inflater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdkSamlProtocolTest {

    private static final String SP = "https://console.test/api/v1/auth/sso/saml/metadata";
    private static final String ACS = "https://console.test/api/v1/auth/sso/saml/acs";
    private static final String REQUEST_ID = "_req0123456789abcdef";
    private static final String A = JdkSamlProtocol.ASSERTION_NS;

    private final JdkSamlProtocol saml = new JdkSamlProtocol();
    private final SamlTestIdp idp = SamlTestIdp.primary();

    private SamlTestIdp.Spec spec() {
        return new SamlTestIdp.Spec(REQUEST_ID, ACS, SP, "dana@acme.test");
    }

    private SamlProtocol.Expectations expect(Instant now) {
        return new SamlProtocol.Expectations(SamlTestIdp.ENTITY_ID, List.of(idp.certificatePem()), SP, ACS,
                REQUEST_ID, now, Duration.ofMinutes(2));
    }

    private SamlProtocol.VerifiedAssertion verify(String response) {
        return saml.verify(response, expect(Instant.now()));
    }

    private static String reason(Runnable r) {
        try {
            r.run();
        } catch (SsoLoginException e) {
            return e.reason();
        }
        throw new AssertionError("expected an SsoLoginException");
    }

    @Test
    void validSignedAssertionIsAccepted() {
        SamlTestIdp.Spec spec = spec();
        SamlProtocol.VerifiedAssertion verified = verify(idp.response(spec));
        assertThat(verified.email()).isEqualTo("dana@acme.test");
        assertThat(verified.name()).isEqualTo("Saml User");
        assertThat(verified.assertionId()).isEqualTo(spec.assertionId);
        assertThat(verified.expiresAt()).isAfter(Instant.now());
        assertThat(saml.inResponseTo(idp.response(spec))).isEqualTo(REQUEST_ID);
    }

    @Test
    void signedResponseWithUnsignedAssertionIsAccepted() {
        SamlTestIdp.Spec spec = spec();
        spec.signResponse = true;
        spec.signAssertion = false;
        assertThat(verify(idp.response(spec)).email()).isEqualTo("dana@acme.test");
    }

    @Test
    void bothSignedIsAccepted() {
        SamlTestIdp.Spec spec = spec();
        spec.signResponse = true;
        assertThat(verify(idp.response(spec)).email()).isEqualTo("dana@acme.test");
    }

    @Test
    void secondCertificateDuringRolloverIsAccepted() {
        SamlTestIdp other = SamlTestIdp.other();
        String response = other.response(spec());
        SamlProtocol.Expectations rollover = new SamlProtocol.Expectations(SamlTestIdp.ENTITY_ID,
                List.of(idp.certificatePem(), other.certificatePem()), SP, ACS, REQUEST_ID, Instant.now(),
                Duration.ofMinutes(2));
        assertThat(saml.verify(response, rollover).email()).isEqualTo("dana@acme.test");
    }

    @Test
    void wrongCertificateIsRefused() {
        String response = SamlTestIdp.other().response(spec());
        assertThat(reason(() -> verify(response))).isEqualTo("SAML_SIGNATURE_INVALID");
    }

    @Test
    void unsignedResponseIsRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.signAssertion = false;
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_UNSIGNED");
    }

    @Test
    void tamperedSignedAssertionIsRefused() {
        Document doc = idp.document(spec(), d -> {
            Element nameId = (Element) d.getElementsByTagNameNS(A, "NameID").item(0);
            nameId.setTextContent("mallory@acme.test");
        });
        assertThat(reason(() -> verify(SamlTestIdp.encode(doc)))).isEqualTo("SAML_SIGNATURE_INVALID");
    }

    @Test
    void expiredAssertionIsRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.issuedAt = Instant.now().minus(Duration.ofMinutes(30));
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_EXPIRED");
    }

    @Test
    void notYetValidAssertionIsRefusedButSmallSkewIsTolerated() {
        SamlTestIdp.Spec future = spec();
        future.issuedAt = Instant.now().plus(Duration.ofMinutes(10));
        assertThat(reason(() -> verify(idp.response(future)))).isEqualTo("SAML_NOT_YET_VALID");

        SamlTestIdp.Spec skewed = spec();
        skewed.issuedAt = Instant.now().plus(Duration.ofSeconds(60));
        assertThat(verify(idp.response(skewed)).email()).isEqualTo("dana@acme.test");
    }

    @Test
    void wrongAudienceIsRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.audience = "https://other-sp.test";
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_AUDIENCE_MISMATCH");
    }

    @Test
    void wrongIssuerIsRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.issuer = "https://evil.test/saml";
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_ISSUER_MISMATCH");
    }

    @Test
    void wrongRecipientAndDestinationAreRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.acsUrl = "https://evil.test/acs";
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_DESTINATION_MISMATCH");

        // Destination fixed up by an attacker (Response unsigned): the signed Recipient still fails.
        Document doc = idp.document(spec, d -> d.getDocumentElement().setAttribute("Destination", ACS));
        assertThat(reason(() -> verify(SamlTestIdp.encode(doc)))).isEqualTo("SAML_SUBJECT_CONFIRMATION_INVALID");
    }

    @Test
    void wrongInResponseToIsRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.requestId = "_someone-else";
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_IN_RESPONSE_TO_MISMATCH");
    }

    @Test
    void errorStatusIsRefused() {
        SamlTestIdp.Spec spec = spec();
        spec.status = "urn:oasis:names:tc:SAML:2.0:status:Requester";
        assertThat(reason(() -> verify(idp.response(spec)))).isEqualTo("SAML_STATUS_NOT_SUCCESS");
    }

    @Test
    void duplicatedAssertionIsRefused() {
        // XSW: an evil copy next to the signed original.
        Document doc = idp.document(spec(), d -> {
            Element response = d.getDocumentElement();
            Element original = (Element) response.getElementsByTagNameNS(A, "Assertion").item(0);
            Element evil = (Element) original.cloneNode(true);
            evil.setAttribute("ID", "_evil");
            evil.getElementsByTagNameNS(A, "NameID").item(0).setTextContent("mallory@acme.test");
            response.insertBefore(evil, original);
        });
        assertThat(reason(() -> verify(SamlTestIdp.encode(doc)))).isEqualTo("SAML_ASSERTION_COUNT");
    }

    @Test
    void wrappedAssertionIsRefused() {
        // XSW: the signed original hidden in an Extensions element, an unsigned evil assertion in its place.
        Document doc = idp.document(spec(), d -> {
            Element response = d.getDocumentElement();
            Element original = (Element) response.getElementsByTagNameNS(A, "Assertion").item(0);
            Element evil = (Element) original.cloneNode(true);
            evil.getElementsByTagNameNS(A, "NameID").item(0).setTextContent("mallory@acme.test");
            evil.removeChild(evil.getElementsByTagNameNS(JdkSamlProtocol.DSIG_NS, "Signature").item(0));
            Element extensions = d.createElementNS(JdkSamlProtocol.PROTOCOL_NS, "samlp:Extensions");
            response.replaceChild(evil, original);
            extensions.appendChild(original);
            response.insertBefore(extensions, response.getFirstChild().getNextSibling());
        });
        String reason = reason(() -> verify(SamlTestIdp.encode(doc)));
        assertThat(reason).isIn("SAML_ASSERTION_COUNT", "SAML_DUPLICATE_ID");
    }

    @Test
    void signatureReferencingAnotherElementIsRefused() {
        // The assertion's signature points at the Response ID instead of the assertion itself.
        Document doc = idp.document(spec(), d -> {
            Element response = d.getDocumentElement();
            Element assertion = (Element) response.getElementsByTagNameNS(A, "Assertion").item(0);
            assertion.setAttribute("ID", "_renamed");
        });
        assertThat(reason(() -> verify(SamlTestIdp.encode(doc)))).isIn("SAML_SIGNATURE_REFERENCE",
                "SAML_SIGNATURE_INVALID");
    }

    @Test
    void doctypeAndExternalEntitiesAreRefused() {
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<samlp:Response xmlns:samlp=\"" + JdkSamlProtocol.PROTOCOL_NS + "\" ID=\"_r\" Version=\"2.0\""
                + " InResponseTo=\"" + REQUEST_ID + "\">&x;</samlp:Response>";
        assertThat(reason(() -> verify(SamlTestIdp.encode(xxe)))).isEqualTo("SAML_MALFORMED");
        assertThat(reason(() -> saml.inResponseTo(SamlTestIdp.encode(xxe)))).isEqualTo("SAML_MALFORMED");
    }

    @Test
    void garbageAndOversizedInputAreRefused() {
        assertThat(reason(() -> verify("not base64 !!"))).isEqualTo("SAML_MALFORMED");
        assertThat(reason(() -> verify("A".repeat(JdkSamlProtocol.MAX_RESPONSE_LENGTH + 1)))).isEqualTo("SAML_MALFORMED");
        assertThat(reason(() -> verify(SamlTestIdp.encode("<foo/>")))).isEqualTo("SAML_MALFORMED");
    }

    @Test
    void authnRequestIsDeflatedAndCarriesTheRelayState() throws Exception {
        String url = saml.authnRequestUrl("https://idp.test/sso?tenant=1", REQUEST_ID, SP, ACS, "relay-1",
                Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(url).startsWith("https://idp.test/sso?tenant=1&SAMLRequest=").endsWith("&RelayState=relay-1");
        String encoded = URLDecoder.decode(url.substring(url.indexOf("SAMLRequest=") + 12, url.indexOf("&RelayState")),
                StandardCharsets.UTF_8);
        byte[] xml = new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)),
                new Inflater(true)).readAllBytes();
        assertThat(new String(xml, StandardCharsets.UTF_8)).contains("ID=\"" + REQUEST_ID + "\"",
                "AssertionConsumerServiceURL=\"" + ACS + "\"", "<saml:Issuer>" + SP + "</saml:Issuer>",
                "HTTP-POST");
    }

    @Test
    void metadataImportAndServiceProviderMetadata() {
        SamlProtocol.IdpMetadata metadata = saml.parseIdpMetadata(idp.metadata("https://idp.test/sso"));
        assertThat(metadata.entityId()).isEqualTo(SamlTestIdp.ENTITY_ID);
        assertThat(metadata.ssoUrl()).isEqualTo("https://idp.test/sso");
        assertThat(metadata.certificates()).containsExactly(saml.parseCertificate(idp.certificatePem()).pem());
        assertThatThrownBy(() -> saml.parseIdpMetadata("<x/>")).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> saml.parseIdpMetadata("<!DOCTYPE x [<!ENTITY a \"b\">]><x>&a;</x>"))
                .isInstanceOf(DomainException.class);

        assertThat(saml.serviceProviderMetadata(SP, ACS)).contains("entityID=\"" + SP + "\"",
                "Location=\"" + ACS + "\"", "WantAssertionsSigned=\"true\"");
    }

    @Test
    void certificateParsing() {
        SamlProtocol.CertificateInfo info = saml.parseCertificate(idp.certificatePem());
        assertThat(info.subject()).contains("PayOps360 test idp IdP");
        assertThat(info.sha256Fingerprint()).hasSize(95);
        // Bare base64 without the PEM armour is accepted too.
        String bare = idp.certificatePem().replace("-----BEGIN CERTIFICATE-----", "")
                .replace("-----END CERTIFICATE-----", "");
        assertThat(saml.parseCertificate(bare).pem()).isEqualTo(info.pem());
        assertThatThrownBy(() -> saml.parseCertificate("garbage")).isInstanceOf(DomainException.class);
    }
}
