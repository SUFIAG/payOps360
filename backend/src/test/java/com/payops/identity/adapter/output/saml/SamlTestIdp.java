package com.payops.identity.adapter.output.saml;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.keyinfo.KeyInfo;
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A test identity provider: builds SAML Responses and signs them with a fixed test key pair
 * ({@code src/test/resources/saml/*.p12}, test-only, password "changeit").
 */
public final class SamlTestIdp {

    public static final String ENTITY_ID = "https://idp.test.example/saml";
    private static final String P = JdkSamlProtocol.PROTOCOL_NS;
    private static final String A = JdkSamlProtocol.ASSERTION_NS;

    private final PrivateKey key;
    private final X509Certificate certificate;

    private SamlTestIdp(String name) {
        try (InputStream in = SamlTestIdp.class.getResourceAsStream("/saml/" + name + ".p12")) {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(in, "changeit".toCharArray());
            key = (PrivateKey) store.getKey(name, "changeit".toCharArray());
            certificate = (X509Certificate) store.getCertificate(name);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The production SAML protocol implementation, for application-service tests. */
    public static com.payops.identity.application.port.output.SamlProtocol protocol() {
        return new JdkSamlProtocol();
    }

    /** The IdP whose certificate tests configure. */
    public static SamlTestIdp primary() {
        return new SamlTestIdp("idp");
    }

    /** Another key pair, for "signed with the wrong certificate". */
    public static SamlTestIdp other() {
        return new SamlTestIdp("other");
    }

    public String certificatePem() {
        try {
            return "-----BEGIN CERTIFICATE-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(certificate.getEncoded())
                    + "\n-----END CERTIFICATE-----";
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** What goes into a Response; tests change single fields. */
    public static final class Spec {
        public String requestId;
        public String acsUrl;
        public String audience;
        public String issuer = ENTITY_ID;
        public String assertionId = "_a" + UUID.randomUUID().toString().replace("-", "");
        public String email;
        public String name = "Saml User";
        public Instant issuedAt = Instant.now();
        public Duration lifetime = Duration.ofMinutes(5);
        public boolean signResponse = false;
        public boolean signAssertion = true;
        public String status = "urn:oasis:names:tc:SAML:2.0:status:Success";

        public Spec(String requestId, String acsUrl, String audience, String email) {
            this.requestId = requestId;
            this.acsUrl = acsUrl;
            this.audience = audience;
            this.email = email;
        }
    }

    /** The signed Response, base64 encoded like the SAMLResponse form field. */
    public String response(Spec spec) {
        return encode(document(spec, d -> { }));
    }

    /** Builds and signs the Response, then lets the test tamper with the signed document. */
    public Document document(Spec spec, Consumer<Document> afterSigning) {
        Document doc = parse(xml(spec));
        Element response = doc.getDocumentElement();
        Element assertion = (Element) response.getElementsByTagNameNS(A, "Assertion").item(0);
        if (spec.signAssertion) {
            sign(assertion, (Element) assertion.getElementsByTagNameNS(A, "Issuer").item(0));
        }
        if (spec.signResponse) {
            sign(response, (Element) response.getElementsByTagNameNS(A, "Issuer").item(0));
        }
        afterSigning.accept(doc);
        return doc;
    }

    public static String encode(Document doc) {
        try {
            var transformer = TransformerFactory.newInstance().newTransformer();
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            StringWriter out = new StringWriter();
            transformer.transform(new DOMSource(doc), new StreamResult(out));
            return Base64.getEncoder().encodeToString(out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String encode(String xml) {
        return Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.UTF_8));
    }

    private String xml(Spec s) {
        Instant notBefore = s.issuedAt.minusSeconds(30);
        Instant notOnOrAfter = s.issuedAt.plus(s.lifetime);
        return "<samlp:Response xmlns:samlp=\"" + P + "\" xmlns:saml=\"" + A + "\" ID=\"_r" + UUID.randomUUID()
                + "\" Version=\"2.0\" IssueInstant=\"" + s.issuedAt + "\" Destination=\"" + s.acsUrl
                + "\" InResponseTo=\"" + s.requestId + "\">"
                + "<saml:Issuer>" + s.issuer + "</saml:Issuer>"
                + "<samlp:Status><samlp:StatusCode Value=\"" + s.status + "\"/></samlp:Status>"
                + "<saml:Assertion ID=\"" + s.assertionId + "\" Version=\"2.0\" IssueInstant=\"" + s.issuedAt + "\">"
                + "<saml:Issuer>" + s.issuer + "</saml:Issuer>"
                + "<saml:Subject><saml:NameID Format=\"urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress\">"
                + s.email + "</saml:NameID>"
                + "<saml:SubjectConfirmation Method=\"urn:oasis:names:tc:SAML:2.0:cm:bearer\">"
                + "<saml:SubjectConfirmationData InResponseTo=\"" + s.requestId + "\" NotOnOrAfter=\"" + notOnOrAfter
                + "\" Recipient=\"" + s.acsUrl + "\"/></saml:SubjectConfirmation></saml:Subject>"
                + "<saml:Conditions NotBefore=\"" + notBefore + "\" NotOnOrAfter=\"" + notOnOrAfter + "\">"
                + "<saml:AudienceRestriction><saml:Audience>" + s.audience + "</saml:Audience></saml:AudienceRestriction>"
                + "</saml:Conditions>"
                + "<saml:AuthnStatement AuthnInstant=\"" + s.issuedAt + "\"><saml:AuthnContext><saml:AuthnContextClassRef>"
                + "urn:oasis:names:tc:SAML:2.0:ac:classes:PasswordProtectedTransport</saml:AuthnContextClassRef>"
                + "</saml:AuthnContext></saml:AuthnStatement>"
                + "<saml:AttributeStatement>"
                + "<saml:Attribute Name=\"email\"><saml:AttributeValue>" + s.email + "</saml:AttributeValue></saml:Attribute>"
                + "<saml:Attribute Name=\"displayName\"><saml:AttributeValue>" + s.name + "</saml:AttributeValue></saml:Attribute>"
                + "</saml:AttributeStatement>"
                + "</saml:Assertion></samlp:Response>";
    }

    private void sign(Element element, Element issuer) {
        try {
            element.setIdAttributeNS(null, "ID", true);
            XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
            Reference reference = factory.newReference("#" + element.getAttribute("ID"),
                    factory.newDigestMethod(DigestMethod.SHA256, null),
                    List.of(factory.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null),
                            factory.newTransform(CanonicalizationMethod.EXCLUSIVE, (TransformParameterSpec) null)),
                    null, null);
            SignedInfo signedInfo = factory.newSignedInfo(
                    factory.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE, (C14NMethodParameterSpec) null),
                    factory.newSignatureMethod(SignatureMethod.RSA_SHA256, null), List.of(reference));
            KeyInfoFactory keyInfos = factory.getKeyInfoFactory();
            KeyInfo keyInfo = keyInfos.newKeyInfo(List.of(keyInfos.newX509Data(List.of(certificate))));
            Node next = issuer.getNextSibling();
            DOMSignContext context = new DOMSignContext(key, element, next);
            context.setDefaultNamespacePrefix("ds");
            XMLSignature signature = factory.newXMLSignature(signedInfo, keyInfo);
            signature.sign(context);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            return factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The IdP metadata XML of this test IdP. */
    public String metadata(String ssoUrl) {
        String body = certificatePem().replace("-----BEGIN CERTIFICATE-----", "")
                .replace("-----END CERTIFICATE-----", "").trim();
        return "<md:EntityDescriptor xmlns:md=\"urn:oasis:names:tc:SAML:2.0:metadata\" "
                + "xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\" entityID=\"" + ENTITY_ID + "\">"
                + "<md:IDPSSODescriptor protocolSupportEnumeration=\"urn:oasis:names:tc:SAML:2.0:protocol\">"
                + "<md:KeyDescriptor use=\"signing\"><ds:KeyInfo><ds:X509Data><ds:X509Certificate>" + body
                + "</ds:X509Certificate></ds:X509Data></ds:KeyInfo></md:KeyDescriptor>"
                + "<md:SingleSignOnService Binding=\"urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST\" Location=\""
                + ssoUrl + "/post\"/>"
                + "<md:SingleSignOnService Binding=\"urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect\" Location=\""
                + ssoUrl + "\"/>"
                + "</md:IDPSSODescriptor></md:EntityDescriptor>";
    }
}
