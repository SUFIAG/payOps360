package com.payops.identity.adapter.output.saml;

import com.payops.identity.application.port.output.SamlProtocol;
import com.payops.identity.domain.SsoLoginException;
import com.payops.shared.domain.DomainException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.KeySelector;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.cert.CertificateEncodingException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * SAML 2.0 service provider built on the JDK only: a hardened DOM parser (no DTDs, no external
 * entities, no XInclude) and the JSR 105 XML Signature API in secure validation mode.
 *
 * <p>Verification rules, every one of which must hold:
 * <ul>
 *     <li>the document is a {@code samlp:Response} with Version 2.0, a Success status, an
 *         InResponseTo equal to the stored AuthnRequest ID and, when present, a Destination equal
 *         to the ACS URL;</li>
 *     <li>it contains exactly one {@code saml:Assertion} anywhere, as a direct child of the
 *         Response, and no EncryptedAssertion; every ID attribute in the document is unique;</li>
 *     <li>the Response or the Assertion carries an enveloped signature, as its direct child, with
 *         one Reference whose URI is {@code #} plus the ID of that very element, SHA-256 or
 *         stronger digests, RSA or ECDSA with SHA-256 or stronger, exclusive or inclusive C14N
 *         without comments, validated against a configured certificate only (KeyInfo is
 *         ignored). A signature that is present but invalid fails the response;</li>
 *     <li>Response and Assertion issuers equal the IdP entity ID;</li>
 *     <li>Conditions NotBefore / NotOnOrAfter hold with the clock skew and an AudienceRestriction
 *         names the SP entity ID;</li>
 *     <li>a bearer SubjectConfirmation has Recipient equal to the ACS URL, an unexpired
 *         NotOnOrAfter and the same InResponseTo.</li>
 * </ul>
 * Values are read only from the verified Assertion element, so a signature wrapped around
 * another element can never vouch for what is read.
 */
@Component
class JdkSamlProtocol implements SamlProtocol {

    static final String PROTOCOL_NS = "urn:oasis:names:tc:SAML:2.0:protocol";
    static final String ASSERTION_NS = "urn:oasis:names:tc:SAML:2.0:assertion";
    static final String METADATA_NS = "urn:oasis:names:tc:SAML:2.0:metadata";
    static final String DSIG_NS = XMLSignature.XMLNS;
    private static final String REDIRECT_BINDING = "urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect";
    private static final String POST_BINDING = "urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST";
    private static final String SUCCESS = "urn:oasis:names:tc:SAML:2.0:status:Success";
    private static final String BEARER = "urn:oasis:names:tc:SAML:2.0:cm:bearer";

    /** Base64 Response size limit (the form field); real responses are a few kilobytes. */
    static final int MAX_RESPONSE_LENGTH = 200_000;
    private static final int MAX_METADATA_LENGTH = 500_000;

    private static final Set<String> SIGNATURE_METHODS = Set.of(
            "http://www.w3.org/2001/04/xmldsig-more#rsa-sha256",
            "http://www.w3.org/2001/04/xmldsig-more#rsa-sha384",
            "http://www.w3.org/2001/04/xmldsig-more#rsa-sha512",
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha256",
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha384",
            "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha512");
    private static final Set<String> DIGEST_METHODS = Set.of(
            "http://www.w3.org/2001/04/xmlenc#sha256",
            "http://www.w3.org/2001/04/xmldsig-more#sha384",
            "http://www.w3.org/2001/04/xmlenc#sha512");
    private static final Set<String> C14N_METHODS = Set.of(
            CanonicalizationMethod.EXCLUSIVE, CanonicalizationMethod.INCLUSIVE);
    private static final Set<String> TRANSFORMS = Set.of(
            Transform.ENVELOPED, CanonicalizationMethod.EXCLUSIVE, CanonicalizationMethod.INCLUSIVE);

    private static final List<String> EMAIL_ATTRIBUTES = List.of(
            "email", "mail", "emailaddress", "e-mail", "user.email",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress",
            "urn:oid:0.9.2342.19200300.100.1.3");
    private static final List<String> NAME_ATTRIBUTES = List.of(
            "displayname", "name", "cn",
            "http://schemas.microsoft.com/identity/claims/displayname",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/name",
            "urn:oid:2.16.840.1.113730.3.1.241", "urn:oid:2.5.4.3");
    private static final List<String> GIVEN_NAME_ATTRIBUTES = List.of(
            "givenname", "firstname", "first_name",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/givenname", "urn:oid:2.5.4.42");
    private static final List<String> SURNAME_ATTRIBUTES = List.of(
            "surname", "sn", "lastname", "last_name",
            "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/surname", "urn:oid:2.5.4.4");

    // ------------------------------------------------------------------ AuthnRequest and metadata

    @Override
    public String authnRequestUrl(String idpSsoUrl, String requestId, String spEntityId, String acsUrl,
                                  String relayState, Instant now) {
        String xml = "<samlp:AuthnRequest xmlns:samlp=\"" + PROTOCOL_NS + "\" xmlns:saml=\"" + ASSERTION_NS + "\""
                + " ID=\"" + escape(requestId) + "\" Version=\"2.0\""
                + " IssueInstant=\"" + now.truncatedTo(ChronoUnit.SECONDS) + "\""
                + " Destination=\"" + escape(idpSsoUrl) + "\""
                + " AssertionConsumerServiceURL=\"" + escape(acsUrl) + "\""
                + " ProtocolBinding=\"" + POST_BINDING + "\">"
                + "<saml:Issuer>" + escape(spEntityId) + "</saml:Issuer>"
                + "<samlp:NameIDPolicy Format=\"urn:oasis:names:tc:SAML:1.1:nameid-format:unspecified\""
                + " AllowCreate=\"true\"/>"
                + "</samlp:AuthnRequest>";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out, new Deflater(Deflater.DEFAULT_COMPRESSION, true))) {
            deflater.write(xml.getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        String encoded = Base64.getEncoder().encodeToString(out.toByteArray());
        return idpSsoUrl + (idpSsoUrl.contains("?") ? "&" : "?")
                + "SAMLRequest=" + URLEncoder.encode(encoded, StandardCharsets.UTF_8)
                + "&RelayState=" + URLEncoder.encode(relayState, StandardCharsets.UTF_8);
    }

    @Override
    public String serviceProviderMetadata(String spEntityId, String acsUrl) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<md:EntityDescriptor xmlns:md=\"" + METADATA_NS + "\" entityID=\"" + escape(spEntityId) + "\">\n"
                + "  <md:SPSSODescriptor AuthnRequestsSigned=\"false\" WantAssertionsSigned=\"true\""
                + " protocolSupportEnumeration=\"" + PROTOCOL_NS + "\">\n"
                + "    <md:NameIDFormat>urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress</md:NameIDFormat>\n"
                + "    <md:AssertionConsumerService Binding=\"" + POST_BINDING + "\" Location=\"" + escape(acsUrl)
                + "\" index=\"0\" isDefault=\"true\"/>\n"
                + "  </md:SPSSODescriptor>\n"
                + "</md:EntityDescriptor>\n";
    }

    @Override
    public IdpMetadata parseIdpMetadata(String xml) {
        if (xml == null || xml.isBlank() || xml.length() > MAX_METADATA_LENGTH) {
            throw new DomainException("SAML_METADATA_INVALID", "Paste the identity provider's metadata XML");
        }
        Document doc;
        try {
            doc = parse(xml);
        } catch (SAXException | java.io.IOException e) {
            throw new DomainException("SAML_METADATA_INVALID", "The metadata is not well-formed XML");
        }
        List<Element> idps = new ArrayList<>();
        NodeList descriptors = doc.getElementsByTagNameNS(METADATA_NS, "EntityDescriptor");
        for (int i = 0; i < descriptors.getLength(); i++) {
            Element descriptor = (Element) descriptors.item(i);
            if (!children(descriptor, METADATA_NS, "IDPSSODescriptor").isEmpty()) {
                idps.add(descriptor);
            }
        }
        if (idps.size() != 1) {
            throw new DomainException("SAML_METADATA_INVALID",
                    "The metadata must describe exactly one identity provider (IDPSSODescriptor)");
        }
        Element entity = idps.get(0);
        Element idp = children(entity, METADATA_NS, "IDPSSODescriptor").get(0);
        String ssoUrl = null;
        for (Element service : children(idp, METADATA_NS, "SingleSignOnService")) {
            if (REDIRECT_BINDING.equals(service.getAttribute("Binding"))) {
                ssoUrl = service.getAttribute("Location").trim();
                break;
            }
        }
        if (ssoUrl == null || ssoUrl.isEmpty()) {
            throw new DomainException("SAML_METADATA_INVALID",
                    "The metadata has no SingleSignOnService with the HTTP-Redirect binding");
        }
        List<String> certificates = new ArrayList<>();
        for (Element key : children(idp, METADATA_NS, "KeyDescriptor")) {
            String use = key.getAttribute("use");
            if (!use.isEmpty() && !"signing".equals(use)) {
                continue;
            }
            NodeList certs = key.getElementsByTagNameNS(DSIG_NS, "X509Certificate");
            for (int i = 0; i < certs.getLength(); i++) {
                String pem = parseCertificate(certs.item(i).getTextContent()).pem();
                if (!certificates.contains(pem)) {
                    certificates.add(pem);
                }
            }
        }
        if (certificates.isEmpty()) {
            throw new DomainException("SAML_METADATA_INVALID", "The metadata has no signing certificate");
        }
        if (certificates.size() > 2) {
            throw new DomainException("SAML_METADATA_INVALID",
                    "The metadata lists more than two signing certificates; enter the active ones by hand");
        }
        return new IdpMetadata(entity.getAttribute("entityID").trim(), ssoUrl, List.copyOf(certificates));
    }

    @Override
    public CertificateInfo parseCertificate(String pem) {
        if (pem == null || pem.isBlank() || pem.length() > 20_000) {
            throw new DomainException("SAML_CERTIFICATE_INVALID", "Paste the IdP signing certificate (PEM)");
        }
        String body = pem.replace("-----BEGIN CERTIFICATE-----", "").replace("-----END CERTIFICATE-----", "")
                .replaceAll("\\s", "");
        X509Certificate certificate;
        try {
            byte[] der = Base64.getDecoder().decode(body);
            certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(der));
        } catch (IllegalArgumentException | CertificateException | ClassCastException e) {
            throw new DomainException("SAML_CERTIFICATE_INVALID", "The signing certificate is not a valid X.509 PEM");
        }
        PublicKey key = certificate.getPublicKey();
        if (key instanceof RSAPublicKey rsa) {
            if (rsa.getModulus().bitLength() < 2048) {
                throw new DomainException("SAML_CERTIFICATE_INVALID", "RSA signing keys need at least 2048 bits");
            }
        } else if (!(key instanceof ECPublicKey)) {
            throw new DomainException("SAML_CERTIFICATE_INVALID", "Only RSA and EC signing keys are supported");
        }
        try {
            byte[] der = certificate.getEncoded();
            String encoded = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der);
            String canonical = "-----BEGIN CERTIFICATE-----\n" + encoded + "\n-----END CERTIFICATE-----";
            String fingerprint = HexFormat.ofDelimiter(":").withUpperCase()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(der));
            return new CertificateInfo(canonical, certificate.getSubjectX500Principal().getName(),
                    certificate.getNotAfter().toInstant(), fingerprint);
        } catch (CertificateEncodingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ Response verification

    @Override
    public String inResponseTo(String samlResponse) {
        Element response = parseResponse(samlResponse).getDocumentElement();
        String value = response.getAttribute("InResponseTo");
        if (value.isEmpty() || value.length() > 80) {
            throw new SsoLoginException("SAML_UNSOLICITED");
        }
        return value;
    }

    @Override
    public VerifiedAssertion verify(String samlResponse, Expectations exp) {
        Document doc = parseResponse(samlResponse);
        Element response = doc.getDocumentElement();
        if (!"2.0".equals(response.getAttribute("Version"))) {
            throw new SsoLoginException("SAML_VERSION");
        }
        String responseId = response.getAttribute("ID");
        if (responseId.isEmpty()) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
        if (!exp.requestId().equals(response.getAttribute("InResponseTo"))) {
            throw new SsoLoginException("SAML_IN_RESPONSE_TO_MISMATCH");
        }
        String destination = response.getAttribute("Destination");
        if (!destination.isEmpty() && !destination.equals(exp.acsUrl())) {
            throw new SsoLoginException("SAML_DESTINATION_MISMATCH");
        }
        requireUniqueIds(doc);

        // Status before anything else: an IdP error response is usually unsigned.
        Element status = single(response, PROTOCOL_NS, "Status", "SAML_MALFORMED");
        Element statusCode = single(status, PROTOCOL_NS, "StatusCode", "SAML_MALFORMED");
        if (!SUCCESS.equals(statusCode.getAttribute("Value"))) {
            throw new SsoLoginException("SAML_STATUS_NOT_SUCCESS");
        }

        // Exactly one assertion in the whole document, directly under the Response.
        if (doc.getElementsByTagNameNS(ASSERTION_NS, "EncryptedAssertion").getLength() > 0) {
            throw new SsoLoginException("SAML_ENCRYPTED_ASSERTION_UNSUPPORTED");
        }
        NodeList allAssertions = doc.getElementsByTagNameNS(ASSERTION_NS, "Assertion");
        List<Element> directAssertions = children(response, ASSERTION_NS, "Assertion");
        if (allAssertions.getLength() != 1 || directAssertions.size() != 1) {
            throw new SsoLoginException("SAML_ASSERTION_COUNT");
        }
        Element assertion = directAssertions.get(0);
        String assertionId = assertion.getAttribute("ID");
        if (assertionId.isEmpty() || assertionId.length() > 256 || !"2.0".equals(assertion.getAttribute("Version"))) {
            throw new SsoLoginException("SAML_MALFORMED");
        }

        // Signatures: on the Response (covers the assertion) and/or on the Assertion itself.
        List<PublicKey> keys = exp.certificates().stream().map(JdkSamlProtocol::publicKey).toList();
        boolean responseSigned = verifyEnvelopedSignature(response, assertion, keys);
        boolean assertionSigned = verifyEnvelopedSignature(assertion, response, keys);
        if (!responseSigned && !assertionSigned) {
            throw new SsoLoginException("SAML_UNSIGNED");
        }

        // Issuers.
        List<Element> responseIssuer = children(response, ASSERTION_NS, "Issuer");
        if (responseIssuer.size() > 1 || (responseIssuer.size() == 1
                && !exp.idpEntityId().equals(text(responseIssuer.get(0))))) {
            throw new SsoLoginException("SAML_ISSUER_MISMATCH");
        }
        Element assertionIssuer = single(assertion, ASSERTION_NS, "Issuer", "SAML_ISSUER_MISMATCH");
        if (!exp.idpEntityId().equals(text(assertionIssuer))) {
            throw new SsoLoginException("SAML_ISSUER_MISMATCH");
        }

        Instant now = exp.now();
        Instant latest = now.minus(exp.clockSkew());   // NotOnOrAfter must be after this
        Instant earliest = now.plus(exp.clockSkew());  // NotBefore must not be after this

        // Conditions.
        Element conditions = single(assertion, ASSERTION_NS, "Conditions", "SAML_CONDITIONS_MISSING");
        Instant notBefore = time(conditions.getAttribute("NotBefore"));
        Instant notOnOrAfter = time(conditions.getAttribute("NotOnOrAfter"));
        if (notOnOrAfter == null) {
            throw new SsoLoginException("SAML_CONDITIONS_MISSING");
        }
        if (notBefore != null && notBefore.isAfter(earliest)) {
            throw new SsoLoginException("SAML_NOT_YET_VALID");
        }
        if (!notOnOrAfter.isAfter(latest)) {
            throw new SsoLoginException("SAML_EXPIRED");
        }
        List<Element> restrictions = children(conditions, ASSERTION_NS, "AudienceRestriction");
        if (restrictions.isEmpty()) {
            throw new SsoLoginException("SAML_AUDIENCE_MISMATCH");
        }
        for (Element restriction : restrictions) {
            boolean named = children(restriction, ASSERTION_NS, "Audience").stream()
                    .anyMatch(a -> exp.spEntityId().equals(text(a)));
            if (!named) {
                throw new SsoLoginException("SAML_AUDIENCE_MISMATCH");
            }
        }

        // Subject and bearer confirmation.
        Element subject = single(assertion, ASSERTION_NS, "Subject", "SAML_SUBJECT_MISSING");
        Element nameIdElement = single(subject, ASSERTION_NS, "NameID", "SAML_SUBJECT_MISSING");
        if (hasElementChildren(nameIdElement)) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
        String nameId = text(nameIdElement);
        Instant confirmationExpiry = null;
        for (Element confirmation : children(subject, ASSERTION_NS, "SubjectConfirmation")) {
            if (!BEARER.equals(confirmation.getAttribute("Method"))) {
                continue;
            }
            List<Element> data = children(confirmation, ASSERTION_NS, "SubjectConfirmationData");
            if (data.size() != 1) {
                continue;
            }
            Element d = data.get(0);
            Instant expiry = time(d.getAttribute("NotOnOrAfter"));
            boolean ok = exp.acsUrl().equals(d.getAttribute("Recipient"))
                    && expiry != null && expiry.isAfter(latest)
                    && d.getAttribute("NotBefore").isEmpty()
                    && (d.getAttribute("InResponseTo").isEmpty() || exp.requestId().equals(d.getAttribute("InResponseTo")));
            if (ok) {
                confirmationExpiry = expiry;
                break;
            }
        }
        if (confirmationExpiry == null) {
            throw new SsoLoginException("SAML_SUBJECT_CONFIRMATION_INVALID");
        }

        Map<String, String> attributes = attributes(assertion);
        String email = first(attributes, EMAIL_ATTRIBUTES);
        if (email == null && nameId.contains("@")) {
            email = nameId;
        }
        String name = first(attributes, NAME_ATTRIBUTES);
        if (name == null) {
            String given = first(attributes, GIVEN_NAME_ATTRIBUTES);
            String surname = first(attributes, SURNAME_ATTRIBUTES);
            String joined = ((given == null ? "" : given) + " " + (surname == null ? "" : surname)).trim();
            name = joined.isEmpty() ? null : joined;
        }
        Instant expiresAt = notOnOrAfter.isAfter(confirmationExpiry) ? notOnOrAfter : confirmationExpiry;
        return new VerifiedAssertion(assertionId, expiresAt.plus(exp.clockSkew()), nameId, email, name);
    }

    /**
     * Verifies the enveloped signature that is a direct child of {@code signed}, if any.
     *
     * @return false when there is none; true when it is valid
     * @throws SsoLoginException when a signature is present but malformed, uses a forbidden
     *                           algorithm, references any other element, or does not validate
     */
    private static boolean verifyEnvelopedSignature(Element signed, Element other, List<PublicKey> keys) {
        List<Element> signatures = children(signed, DSIG_NS, "Signature");
        if (signatures.isEmpty()) {
            return false;
        }
        if (signatures.size() > 1) {
            throw new SsoLoginException("SAML_SIGNATURE_INVALID");
        }
        Element signatureElement = signatures.get(0);
        String id = signed.getAttribute("ID");
        XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
        for (PublicKey key : keys) {
            DOMValidateContext context = new DOMValidateContext(KeySelector.singletonKeySelector(key), signatureElement);
            context.setProperty("org.jcp.xml.dsig.secureValidation", Boolean.TRUE);
            // Only these two elements resolve as same-document references; nothing else is an ID.
            context.setIdAttributeNS(signed, null, "ID");
            if (!other.getAttribute("ID").isEmpty()) {
                context.setIdAttributeNS(other, null, "ID");
            }
            try {
                XMLSignature signature = factory.unmarshalXMLSignature(context);
                requireAllowedAlgorithms(signature.getSignedInfo(), id);
                if (signature.validate(context)) {
                    return true;
                }
            } catch (SsoLoginException e) {
                throw e;
            } catch (Exception e) {
                throw new SsoLoginException("SAML_SIGNATURE_INVALID");
            }
        }
        throw new SsoLoginException("SAML_SIGNATURE_INVALID");
    }

    private static void requireAllowedAlgorithms(SignedInfo info, String expectedId) {
        if (!C14N_METHODS.contains(info.getCanonicalizationMethod().getAlgorithm())
                || !SIGNATURE_METHODS.contains(info.getSignatureMethod().getAlgorithm())) {
            throw new SsoLoginException("SAML_SIGNATURE_ALGORITHM");
        }
        List<?> references = info.getReferences();
        if (references.size() != 1) {
            throw new SsoLoginException("SAML_SIGNATURE_INVALID");
        }
        Reference reference = (Reference) references.get(0);
        if (!("#" + expectedId).equals(reference.getURI())) {
            throw new SsoLoginException("SAML_SIGNATURE_REFERENCE");
        }
        if (!DIGEST_METHODS.contains(reference.getDigestMethod().getAlgorithm())) {
            throw new SsoLoginException("SAML_SIGNATURE_ALGORITHM");
        }
        boolean enveloped = false;
        for (Object t : reference.getTransforms()) {
            String algorithm = ((Transform) t).getAlgorithm();
            if (!TRANSFORMS.contains(algorithm)) {
                throw new SsoLoginException("SAML_SIGNATURE_ALGORITHM");
            }
            enveloped |= Transform.ENVELOPED.equals(algorithm);
        }
        if (!enveloped) {
            throw new SsoLoginException("SAML_SIGNATURE_INVALID");
        }
    }

    private static void requireUniqueIds(Document doc) {
        Set<String> seen = new HashSet<>();
        NodeList all = doc.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            for (String attribute : new String[]{"ID", "Id", "id"}) {
                if (e.hasAttributeNS(null, attribute) && !seen.add(e.getAttributeNS(null, attribute))) {
                    throw new SsoLoginException("SAML_DUPLICATE_ID");
                }
            }
        }
    }

    private static Map<String, String> attributes(Element assertion) {
        Map<String, String> values = new java.util.LinkedHashMap<>();
        for (Element statement : children(assertion, ASSERTION_NS, "AttributeStatement")) {
            for (Element attribute : children(statement, ASSERTION_NS, "Attribute")) {
                List<Element> attributeValues = children(attribute, ASSERTION_NS, "AttributeValue");
                if (attributeValues.isEmpty() || hasElementChildren(attributeValues.get(0))) {
                    continue;
                }
                String value = text(attributeValues.get(0));
                if (!value.isEmpty()) {
                    values.putIfAbsent(attribute.getAttribute("Name").trim().toLowerCase(Locale.ROOT), value);
                    String friendly = attribute.getAttribute("FriendlyName").trim().toLowerCase(Locale.ROOT);
                    if (!friendly.isEmpty()) {
                        values.putIfAbsent(friendly, value);
                    }
                }
            }
        }
        return values;
    }

    private static String first(Map<String, String> attributes, List<String> names) {
        for (String name : names) {
            String value = attributes.get(name);
            if (value != null) {
                return value.length() > 320 ? value.substring(0, 320) : value;
            }
        }
        return null;
    }

    private static PublicKey publicKey(String pem) {
        try {
            String body = pem.replace("-----BEGIN CERTIFICATE-----", "").replace("-----END CERTIFICATE-----", "")
                    .replaceAll("\\s", "");
            return CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(body))).getPublicKey();
        } catch (IllegalArgumentException | CertificateException e) {
            throw new SsoLoginException("SAML_CERTIFICATE_INVALID");
        }
    }

    // ------------------------------------------------------------------ XML helpers

    private static Document parseResponse(String samlResponse) {
        if (samlResponse == null || samlResponse.isBlank() || samlResponse.length() > MAX_RESPONSE_LENGTH) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
        byte[] xml;
        try {
            xml = Base64.getMimeDecoder().decode(samlResponse.trim());
        } catch (IllegalArgumentException e) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
        Document doc;
        try {
            doc = parse(new String(xml, StandardCharsets.UTF_8));
        } catch (SAXException | java.io.IOException e) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
        Element root = doc.getDocumentElement();
        if (!PROTOCOL_NS.equals(root.getNamespaceURI()) || !"Response".equals(root.getLocalName())) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
        return doc;
    }

    /** Parses untrusted XML with DTDs, external entities and XInclude disabled. */
    static Document parse(String xml) throws SAXException, java.io.IOException {
        DocumentBuilder builder = newBuilder();
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private static DocumentBuilder newBuilder() {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> {
                throw new SAXException("External entities are not allowed");
            });
            builder.setErrorHandler(new org.xml.sax.ErrorHandler() {
                @Override
                public void warning(SAXParseException e) {
                }

                @Override
                public void error(SAXParseException e) throws SAXException {
                    throw e;
                }

                @Override
                public void fatalError(SAXParseException e) throws SAXException {
                    throw e;
                }
            });
            return builder;
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("Secure XML parsing is not available", e);
        }
    }

    private static List<Element> children(Element parent, String namespace, String localName) {
        List<Element> result = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && namespace.equals(n.getNamespaceURI())
                    && localName.equals(n.getLocalName())) {
                result.add((Element) n);
            }
        }
        return result;
    }

    private static Element single(Element parent, String namespace, String localName, String reason) {
        List<Element> found = children(parent, namespace, localName);
        if (found.size() != 1) {
            throw new SsoLoginException(reason);
        }
        return found.get(0);
    }

    private static boolean hasElementChildren(Element element) {
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                return true;
            }
        }
        return false;
    }

    /** All text of the element (comments excluded, so a comment cannot truncate a value). */
    private static String text(Element element) {
        String value = element.getTextContent();
        return value == null ? "" : value.trim();
    }

    private static Instant time(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException e) {
            throw new SsoLoginException("SAML_MALFORMED");
        }
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
