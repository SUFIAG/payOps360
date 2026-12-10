package com.payops.iso20022.application.service;

import com.payops.iso20022.application.port.input.SchemaValidationUseCase;
import com.payops.shared.domain.DomainException;
import org.springframework.stereotype.Service;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * XSD validation of ISO 20022 documents. The schemas are the official, unmodified message
 * definitions from the iso20022.org message catalogue, bundled under
 * {@code classpath:iso20022/xsd/<message>.xsd}.
 *
 * <p>Hardened against XML attacks: documents with a DOCTYPE are rejected outright (no DTDs, so no
 * external or recursive entities), external schema and DTD access are disabled on both the schema
 * factory and every validator, and {@link XMLConstants#FEATURE_SECURE_PROCESSING} bounds parser
 * resources. Compiled {@link Schema}s are thread-safe and cached; a {@link Validator} is created
 * per call.
 */
@Service
public class SchemaValidator implements SchemaValidationUseCase {

    private static final String XSD_LOCATION = "iso20022/xsd/";

    private final Map<String, Schema> schemas = new ConcurrentHashMap<>();
    private final SAXParserFactory parsers;

    public SchemaValidator() {
        try {
            parsers = SAXParserFactory.newInstance();
            parsers.setNamespaceAware(true);
            parsers.setXIncludeAware(false);
            parsers.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            parsers.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            parsers.setFeature("http://xml.org/sax/features/external-general-entities", false);
            parsers.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            parsers.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        } catch (ParserConfigurationException | SAXException e) {
            throw new IllegalStateException("Cannot configure a secure XML parser", e);
        }
    }

    @Override
    public ValidationResult validate(String messageType, String xml) {
        Schema schema = schema(messageType);
        List<String> errors = new ArrayList<>();
        if (xml == null || xml.isBlank()) {
            return new ValidationResult(false, List.of("Document is empty"));
        }
        try {
            XMLReader reader = parsers.newSAXParser().getXMLReader();
            Validator validator = schema.newValidator();
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            validator.setErrorHandler(new Collector(errors));
            validator.validate(new SAXSource(reader, new InputSource(new StringReader(xml))));
        } catch (SAXParseException e) {
            add(errors, e); // fatal error (malformed XML or DOCTYPE), already reported if the handler saw it
        } catch (SAXException | ParserConfigurationException e) {
            errors.add(e.getMessage());
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read the document", e);
        }
        return new ValidationResult(errors.isEmpty(), errors);
    }

    private Schema schema(String messageType) {
        if (messageType == null || !SUPPORTED.contains(messageType)) {
            throw new DomainException("ISO20022_UNKNOWN_MESSAGE_TYPE",
                    "No schema is bundled for ISO 20022 message type " + messageType + ".");
        }
        return schemas.computeIfAbsent(messageType, SchemaValidator::compile);
    }

    private static Schema compile(String messageType) {
        String path = XSD_LOCATION + messageType + ".xsd";
        URL url = SchemaValidator.class.getClassLoader().getResource(path);
        if (url == null) {
            throw new IllegalStateException("Missing ISO 20022 schema " + path);
        }
        try (InputStream in = url.openStream()) {
            SchemaFactory factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            return factory.newSchema(new StreamSource(in, url.toExternalForm()));
        } catch (SAXException | IOException e) {
            throw new IllegalStateException("Cannot compile ISO 20022 schema " + path, e);
        }
    }

    private static void add(List<String> errors, SAXParseException e) {
        String message = "line " + e.getLineNumber() + ", column " + e.getColumnNumber() + ": " + e.getMessage();
        if (errors.size() < ValidationResult.MAX_ERRORS && !errors.contains(message)) {
            errors.add(message);
        }
    }

    private record Collector(List<String> errors) implements ErrorHandler {

        @Override
        public void warning(SAXParseException e) {
            // Warnings do not make a document invalid.
        }

        @Override
        public void error(SAXParseException e) {
            add(errors, e);
        }

        @Override
        public void fatalError(SAXParseException e) throws SAXParseException {
            add(errors, e);
            throw e;
        }
    }
}
