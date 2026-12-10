package com.payops.billing.adapter.output.zatca;

import com.payops.billing.application.port.output.ZatcaSigner;
import com.payops.billing.domain.Invoice;
import com.payops.billing.domain.ZatcaInvoice;
import com.payops.billing.domain.ZatcaQr;
import org.apache.xml.security.c14n.Canonicalizer;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.DERPrintableString;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.ExtensionsGenerator;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.pkcs.PKCS10CertificationRequest;
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * UBL 2.1 invoices with the ZATCA cryptographic stamp, following the ZATCA e-invoicing SDK:
 * the invoice hash is SHA-256 over the C14N 1.1 form of the document without UBLExtensions,
 * cac:Signature and the QR reference; the signature is ECDSA (secp256k1) with SHA-256 over the hash
 * bytes; the XAdES signed properties and certificate digests are base64 of the hex SHA-256, as the
 * SDK computes them. The document body is written without whitespace between elements, so the hash
 * does not depend on formatting.
 */
@Component
class BcZatcaSigner implements ZatcaSigner {

    private static final Provider BC = new BouncyCastleProvider();
    private static final ZoneId RIYADH = ZoneId.of("Asia/Riyadh");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final String QR_REF = "<cac:AdditionalDocumentReference><cbc:ID>QR</cbc:ID>";

    static {
        org.apache.xml.security.Init.init();
    }

    @Override
    public KeyAndCsr newKey(CsrProfile p) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", BC);
            generator.initialize(new ECGenParameterSpec("secp256k1"));
            KeyPair pair = generator.generateKeyPair();
            X500Name subject = new X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.C, "SA")
                    .addRDN(BCStyle.OU, p.organizationUnit()).addRDN(BCStyle.O, p.organizationName())
                    .addRDN(BCStyle.CN, p.commonName()).build();
            X500Name san = new X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.SURNAME, p.egsSerial())
                    .addRDN(BCStyle.UID, p.vatNumber()).addRDN(BCStyle.T, p.invoiceTypes())
                    .addRDN(new ASN1ObjectIdentifier("2.5.4.26"), p.location())
                    .addRDN(BCStyle.BUSINESS_CATEGORY, p.industry()).build();
            ExtensionsGenerator extensions = new ExtensionsGenerator();
            extensions.addExtension(new ASN1ObjectIdentifier("1.3.6.1.4.1.311.20.2"), false,
                    new DERPrintableString(p.environment().certificateTemplate()));
            extensions.addExtension(Extension.subjectAlternativeName, false,
                    new GeneralNames(new GeneralName(GeneralName.directoryName, san)));
            PKCS10CertificationRequest csr = new JcaPKCS10CertificationRequestBuilder(subject, pair.getPublic())
                    .addAttribute(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest, extensions.generate())
                    .build(new JcaContentSignerBuilder("SHA256withECDSA").setProvider(BC).build(pair.getPrivate()));
            StringWriter pem = new StringWriter();
            try (JcaPEMWriter writer = new JcaPEMWriter(pem)) {
                writer.writeObject(csr);
            }
            return new KeyAndCsr(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()),
                    Base64.getEncoder().encodeToString(pem.toString().getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException("Could not create the EGS key and CSR", e);
        }
    }

    @Override
    public Instant certificateExpiry(String certificate) {
        return certificate(certificate).getNotAfter().toInstant();
    }

    @Override
    public Signed sign(ZatcaInvoice invoice, String privateKey, String certificate) {
        try {
            X509Certificate cert = certificate(certificate);
            String body = body(invoice);
            String invoiceHash = invoiceHash(body);
            PrivateKey key = KeyFactory.getInstance("EC", BC)
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKey)));
            Signature ecdsa = Signature.getInstance("SHA256withECDSA", BC);
            ecdsa.initSign(key);
            ecdsa.update(Base64.getDecoder().decode(invoiceHash));
            String signature = Base64.getEncoder().encodeToString(ecdsa.sign());

            LocalDateTime local = LocalDateTime.ofInstant(invoice.issuedAt(), RIYADH);
            String qr = ZatcaQr.phase2(invoice.seller().name(), invoice.seller().vatNumber(), STAMP.format(local),
                    amount(invoice.totalMinor()), amount(invoice.vatMinor()), invoiceHash, signature,
                    cert.getPublicKey().getEncoded(),
                    invoice.invoiceType() == Invoice.Type.SIMPLIFIED ? cert.getSignature() : null);
            String certHash = hexBase64(certificate.getBytes(StandardCharsets.UTF_8));
            String issuer = String.join(", ", cert.getIssuerX500Principal().getName().split("(?<!\\\\),"));
            String serial = cert.getSerialNumber().toString();
            String signingTime = STAMP.format(LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC));
            String propsHash = hexBase64(signedProperties(signingTime, certHash, issuer, serial, true)
                    .getBytes(StandardCharsets.UTF_8));

            String extensions = extensions(invoiceHash, propsHash, signature, certificate,
                    signedProperties(signingTime, certHash, issuer, serial, false));
            String qrRef = QR_REF + "<cac:Attachment><cbc:EmbeddedDocumentBinaryObject mimeCode=\"text/plain\">" + qr
                    + "</cbc:EmbeddedDocumentBinaryObject></cac:Attachment></cac:AdditionalDocumentReference>";
            String signed = body.replaceFirst("(<Invoice [^>]*>)", "$1" + java.util.regex.Matcher.quoteReplacement(extensions))
                    .replace("<cac:Signature>", qrRef + "<cac:Signature>");
            String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + signed;
            if (!invoiceHash.equals(invoiceHash(xml))) {
                throw new IllegalStateException("Invoice hash changed after signing");
            }
            return new Signed(xml, invoiceHash, qr);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign the invoice", e);
        }
    }

    /** Base64 SHA-256 of the canonical document without UBLExtensions, cac:Signature and the QR reference. */
    static String invoiceHash(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            Element root = doc.getDocumentElement();
            List<Node> remove = new ArrayList<>();
            NodeList children = root.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n instanceof Element e) {
                    String name = e.getLocalName();
                    if ("UBLExtensions".equals(name) || "Signature".equals(name)
                            || ("AdditionalDocumentReference".equals(name) && "QR".equals(firstChildText(e, "ID")))) {
                        remove.add(n);
                    }
                }
            }
            remove.forEach(root::removeChild);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Canonicalizer.getInstance(Canonicalizer.ALGO_ID_C14N11_OMIT_COMMENTS).canonicalizeSubtree(doc, out);
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(out.toByteArray()));
        } catch (Exception e) {
            throw new IllegalStateException("Could not hash the invoice", e);
        }
    }

    private static String firstChildText(Element e, String localName) {
        NodeList list = e.getChildNodes();
        for (int i = 0; i < list.getLength(); i++) {
            if (list.item(i) instanceof Element c && localName.equals(c.getLocalName())) {
                return c.getTextContent();
            }
        }
        return null;
    }

    private static X509Certificate certificate(String base64) {
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509", BC)
                    .generateCertificate(new ByteArrayInputStream(Base64.getDecoder().decode(base64)));
        } catch (Exception e) {
            throw new IllegalArgumentException("Not a valid certificate", e);
        }
    }

    private static String hexBase64(byte[] data) throws Exception {
        String hex = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        return Base64.getEncoder().encodeToString(hex.getBytes(StandardCharsets.UTF_8));
    }

    private static String body(ZatcaInvoice inv) {
        LocalDateTime local = LocalDateTime.ofInstant(inv.issuedAt(), RIYADH);
        String cur = inv.currency();
        StringBuilder x = new StringBuilder(4096);
        x.append("<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"")
                .append(" xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\"")
                .append(" xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"")
                .append(" xmlns:ext=\"urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2\">");
        el(x, "cbc:ProfileID", "reporting:1.0");
        el(x, "cbc:ID", inv.number());
        el(x, "cbc:UUID", inv.uuid().toString());
        el(x, "cbc:IssueDate", local.toLocalDate().toString());
        el(x, "cbc:IssueTime", TIME.format(local));
        x.append("<cbc:InvoiceTypeCode name=\"").append(inv.invoiceType() == Invoice.Type.STANDARD ? "0100000" : "0200000")
                .append("\">").append(inv.typeCode()).append("</cbc:InvoiceTypeCode>");
        el(x, "cbc:DocumentCurrencyCode", cur);
        el(x, "cbc:TaxCurrencyCode", "SAR");
        if (inv.billingReference() != null) {
            x.append("<cac:BillingReference><cac:InvoiceDocumentReference>");
            el(x, "cbc:ID", inv.billingReference());
            x.append("</cac:InvoiceDocumentReference></cac:BillingReference>");
        }
        x.append("<cac:AdditionalDocumentReference><cbc:ID>ICV</cbc:ID>");
        el(x, "cbc:UUID", String.valueOf(inv.icv()));
        x.append("</cac:AdditionalDocumentReference><cac:AdditionalDocumentReference><cbc:ID>PIH</cbc:ID>")
                .append("<cac:Attachment><cbc:EmbeddedDocumentBinaryObject mimeCode=\"text/plain\">")
                .append(esc(inv.previousHash())).append("</cbc:EmbeddedDocumentBinaryObject></cac:Attachment>")
                .append("</cac:AdditionalDocumentReference>");
        x.append("<cac:Signature><cbc:ID>urn:oasis:names:specification:ubl:signature:Invoice</cbc:ID>")
                .append("<cbc:SignatureMethod>urn:oasis:names:specification:ubl:dsig:enveloped:xades</cbc:SignatureMethod>")
                .append("</cac:Signature>");
        party(x, "cac:AccountingSupplierParty", inv.seller(), inv.sellerAddress());
        party(x, "cac:AccountingCustomerParty", inv.buyer(), null);
        x.append("<cac:Delivery>");
        el(x, "cbc:ActualDeliveryDate", inv.supplyDate().toString());
        x.append("</cac:Delivery><cac:PaymentMeans><cbc:PaymentMeansCode>30</cbc:PaymentMeansCode>");
        if (inv.reason() != null) {
            el(x, "cbc:InstructionNote", inv.reason());
        }
        x.append("</cac:PaymentMeans>");
        x.append("<cac:TaxTotal>").append(money("cbc:TaxAmount", inv.vatMinor(), cur))
                .append("<cac:TaxSubtotal>").append(money("cbc:TaxableAmount", inv.subtotalMinor(), cur))
                .append(money("cbc:TaxAmount", inv.vatMinor(), cur)).append(category("cac:TaxCategory"))
                .append("</cac:TaxSubtotal></cac:TaxTotal>");
        x.append("<cac:TaxTotal>").append(money("cbc:TaxAmount", inv.vatMinor(), "SAR")).append("</cac:TaxTotal>");
        x.append("<cac:LegalMonetaryTotal>").append(money("cbc:LineExtensionAmount", inv.subtotalMinor(), cur))
                .append(money("cbc:TaxExclusiveAmount", inv.subtotalMinor(), cur))
                .append(money("cbc:TaxInclusiveAmount", inv.totalMinor(), cur))
                .append(money("cbc:AllowanceTotalAmount", 0, cur)).append(money("cbc:PrepaidAmount", 0, cur))
                .append(money("cbc:PayableAmount", inv.totalMinor(), cur)).append("</cac:LegalMonetaryTotal>");
        int n = 1;
        for (ZatcaInvoice.Line l : inv.lines()) {
            x.append("<cac:InvoiceLine>");
            el(x, "cbc:ID", String.valueOf(n++));
            x.append("<cbc:InvoicedQuantity unitCode=\"PCE\">").append(l.quantity()).append(".000000</cbc:InvoicedQuantity>")
                    .append(money("cbc:LineExtensionAmount", l.amountMinor(), cur))
                    .append("<cac:TaxTotal>").append(money("cbc:TaxAmount", l.vatMinor(), cur))
                    .append(money("cbc:RoundingAmount", l.amountMinor() + l.vatMinor(), cur)).append("</cac:TaxTotal>")
                    .append("<cac:Item>");
            el(x, "cbc:Name", l.name());
            x.append(category("cac:ClassifiedTaxCategory")).append("</cac:Item><cac:Price>")
                    .append(money("cbc:PriceAmount", l.unitPriceMinor(), cur)).append("</cac:Price></cac:InvoiceLine>");
        }
        return x.append("</Invoice>").toString();
    }

    private static void party(StringBuilder x, String tag, Invoice.Party p, ZatcaInvoice.SellerAddress address) {
        x.append('<').append(tag).append("><cac:Party>");
        if (p.crNumber() != null) {
            x.append("<cac:PartyIdentification><cbc:ID schemeID=\"CRN\">").append(esc(p.crNumber()))
                    .append("</cbc:ID></cac:PartyIdentification>");
        }
        x.append("<cac:PostalAddress>");
        if (address != null) {
            opt(x, "cbc:StreetName", address.street() != null ? address.street() : p.address());
            opt(x, "cbc:BuildingNumber", address.buildingNumber());
            opt(x, "cbc:CitySubdivisionName", address.district());
        } else {
            opt(x, "cbc:StreetName", p.address());
        }
        opt(x, "cbc:CityName", p.city());
        opt(x, "cbc:PostalZone", p.postalCode());
        x.append("<cac:Country>");
        el(x, "cbc:IdentificationCode", p.country() == null ? "SA" : p.country());
        x.append("</cac:Country></cac:PostalAddress>");
        if (p.vatNumber() != null) {
            x.append("<cac:PartyTaxScheme>");
            el(x, "cbc:CompanyID", p.vatNumber());
            x.append("<cac:TaxScheme><cbc:ID>VAT</cbc:ID></cac:TaxScheme></cac:PartyTaxScheme>");
        }
        x.append("<cac:PartyLegalEntity>");
        el(x, "cbc:RegistrationName", p.name());
        x.append("</cac:PartyLegalEntity></cac:Party></").append(tag).append('>');
    }

    private static String category(String tag) {
        return "<" + tag + "><cbc:ID>S</cbc:ID><cbc:Percent>" + ZatcaInvoice.VAT_PERCENT
                + "</cbc:Percent><cac:TaxScheme><cbc:ID>VAT</cbc:ID></cac:TaxScheme></" + tag + ">";
    }

    private static String money(String tag, long minor, String currency) {
        return "<" + tag + " currencyID=\"" + currency + "\">" + amount(minor) + "</" + tag + ">";
    }

    private static String amount(long minor) {
        return BigDecimal.valueOf(minor, 2).toPlainString();
    }

    private static void el(StringBuilder x, String tag, String value) {
        x.append('<').append(tag).append('>').append(esc(value)).append("</").append(tag).append('>');
    }

    private static void opt(StringBuilder x, String tag, String value) {
        if (value != null && !value.isBlank()) {
            el(x, tag, value);
        }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#xD;");
    }

    /** The XAdES signed properties, laid out as the ZATCA SDK hashes them. */
    private static String signedProperties(String time, String certHash, String issuer, String serial, boolean forHash) {
        String ds = forHash ? " xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\"" : "";
        String xades = forHash ? " xmlns:xades=\"http://uri.etsi.org/01903/v1.3.2#\"" : "";
        return "<xades:SignedProperties" + xades + " Id=\"xadesSignedProperties\">\n"
                + "                                    <xades:SignedSignatureProperties>\n"
                + "                                        <xades:SigningTime>" + time + "</xades:SigningTime>\n"
                + "                                        <xades:SigningCertificate>\n"
                + "                                            <xades:Cert>\n"
                + "                                                <xades:CertDigest>\n"
                + "                                                    <ds:DigestMethod" + ds + " Algorithm=\"http://www.w3.org/2001/04/xmlenc#sha256\"/>\n"
                + "                                                    <ds:DigestValue" + ds + ">" + certHash + "</ds:DigestValue>\n"
                + "                                                </xades:CertDigest>\n"
                + "                                                <xades:IssuerSerial>\n"
                + "                                                    <ds:X509IssuerName" + ds + ">" + esc(issuer) + "</ds:X509IssuerName>\n"
                + "                                                    <ds:X509SerialNumber" + ds + ">" + serial + "</ds:X509SerialNumber>\n"
                + "                                                </xades:IssuerSerial>\n"
                + "                                            </xades:Cert>\n"
                + "                                        </xades:SigningCertificate>\n"
                + "                                    </xades:SignedSignatureProperties>\n"
                + "                                </xades:SignedProperties>";
    }

    private static String extensions(String invoiceHash, String propsHash, String signature, String certificate,
                                     String signedProperties) {
        return "<ext:UBLExtensions><ext:UBLExtension>"
                + "<ext:ExtensionURI>urn:oasis:names:specification:ubl:dsig:enveloped:xades</ext:ExtensionURI>"
                + "<ext:ExtensionContent><sig:UBLDocumentSignatures"
                + " xmlns:sig=\"urn:oasis:names:specification:ubl:schema:xsd:CommonSignatureComponents-2\""
                + " xmlns:sac=\"urn:oasis:names:specification:ubl:schema:xsd:SignatureAggregateComponents-2\""
                + " xmlns:sbc=\"urn:oasis:names:specification:ubl:schema:xsd:SignatureBasicComponents-2\">"
                + "<sac:SignatureInformation><cbc:ID>urn:oasis:names:specification:ubl:signature:1</cbc:ID>"
                + "<sbc:ReferencedSignatureID>urn:oasis:names:specification:ubl:signature:Invoice</sbc:ReferencedSignatureID>"
                + "<ds:Signature xmlns:ds=\"http://www.w3.org/2000/09/xmldsig#\" Id=\"signature\"><ds:SignedInfo>"
                + "<ds:CanonicalizationMethod Algorithm=\"http://www.w3.org/2006/12/xml-c14n11\"/>"
                + "<ds:SignatureMethod Algorithm=\"http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha256\"/>"
                + "<ds:Reference Id=\"invoiceSignedData\" URI=\"\"><ds:Transforms>"
                + "<ds:Transform Algorithm=\"http://www.w3.org/TR/1999/REC-xpath-19991116\"><ds:XPath>not(//ancestor-or-self::ext:UBLExtensions)</ds:XPath></ds:Transform>"
                + "<ds:Transform Algorithm=\"http://www.w3.org/TR/1999/REC-xpath-19991116\"><ds:XPath>not(//ancestor-or-self::cac:Signature)</ds:XPath></ds:Transform>"
                + "<ds:Transform Algorithm=\"http://www.w3.org/TR/1999/REC-xpath-19991116\"><ds:XPath>not(//ancestor-or-self::cac:AdditionalDocumentReference[cbc:ID='QR'])</ds:XPath></ds:Transform>"
                + "<ds:Transform Algorithm=\"http://www.w3.org/2006/12/xml-c14n11\"/></ds:Transforms>"
                + "<ds:DigestMethod Algorithm=\"http://www.w3.org/2001/04/xmlenc#sha256\"/>"
                + "<ds:DigestValue>" + invoiceHash + "</ds:DigestValue></ds:Reference>"
                + "<ds:Reference Type=\"http://www.w3.org/2000/09/xmldsig#SignatureProperties\" URI=\"#xadesSignedProperties\">"
                + "<ds:DigestMethod Algorithm=\"http://www.w3.org/2001/04/xmlenc#sha256\"/>"
                + "<ds:DigestValue>" + propsHash + "</ds:DigestValue></ds:Reference></ds:SignedInfo>"
                + "<ds:SignatureValue>" + signature + "</ds:SignatureValue>"
                + "<ds:KeyInfo><ds:X509Data><ds:X509Certificate>" + certificate + "</ds:X509Certificate></ds:X509Data></ds:KeyInfo>"
                + "<ds:Object><xades:QualifyingProperties xmlns:xades=\"http://uri.etsi.org/01903/v1.3.2#\" Target=\"signature\">"
                + signedProperties + "</xades:QualifyingProperties></ds:Object></ds:Signature>"
                + "</sac:SignatureInformation></sig:UBLDocumentSignatures></ext:ExtensionContent>"
                + "</ext:UBLExtension></ext:UBLExtensions>";
    }
}
