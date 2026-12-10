package com.payops.screening.adapter.output.lists;

import com.payops.screening.domain.EntryType;
import com.payops.screening.domain.ListSource;
import com.payops.screening.domain.SanctionsEntry;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Streams the UN Security Council consolidated list XML. INDIVIDUAL records give their name in
 * FIRST_NAME..FOURTH_NAME and aliases in INDIVIDUAL_ALIAS/ALIAS_NAME; ENTITY records use
 * FIRST_NAME and ENTITY_ALIAS/ALIAS_NAME. NAME_ORIGINAL_SCRIPT (often Arabic) is kept as an
 * alias. Countries come from NATIONALITY/VALUE and the address COUNTRY elements.
 * DTDs and external entities are disabled.
 */
final class UnConsolidatedParser {

    private UnConsolidatedParser() {
    }

    private static final class Builder {
        final EntryType type;
        String dataId;
        String reference;
        final String[] names = new String[4];
        final Set<String> aliases = new LinkedHashSet<>();
        final Set<String> countries = new LinkedHashSet<>();

        Builder(EntryType type) {
            this.type = type;
        }

        SanctionsEntry build() {
            List<String> parts = new ArrayList<>();
            for (String n : names) {
                if (n != null && !n.isBlank()) {
                    parts.add(n.trim());
                }
            }
            String primary = String.join(" ", parts);
            if (primary.isBlank()) {
                if (aliases.isEmpty()) {
                    return null;
                }
                primary = aliases.iterator().next();
            }
            String finalPrimary = primary;
            String ref = reference != null && !reference.isBlank() ? reference : dataId;
            return new SanctionsEntry(ListSource.UN_CONSOLIDATED, ref == null ? "UN-" + primary.hashCode() : ref,
                    type, primary, aliases.stream().filter(a -> !a.equalsIgnoreCase(finalPrimary)).toList(),
                    new ArrayList<>(countries));
        }
    }

    static List<SanctionsEntry> parse(InputStream xml) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        trySet(factory, XMLConstants.ACCESS_EXTERNAL_DTD);
        List<SanctionsEntry> entries = new ArrayList<>();
        Deque<String> path = new ArrayDeque<>();
        StringBuilder text = new StringBuilder();
        Builder current = null;
        try {
            XMLStreamReader reader = factory.createXMLStreamReader(xml);
            try {
                while (reader.hasNext()) {
                    int event = reader.next();
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        String name = reader.getLocalName();
                        if ("INDIVIDUAL".equals(name)) {
                            current = new Builder(EntryType.INDIVIDUAL);
                        } else if ("ENTITY".equals(name)) {
                            current = new Builder(EntryType.ENTITY);
                        }
                        path.push(name);
                        text.setLength(0);
                    } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                        text.append(reader.getText());
                    } else if (event == XMLStreamConstants.END_ELEMENT) {
                        String name = path.pop();
                        String parent = path.peek();
                        if (current != null) {
                            if ("INDIVIDUAL".equals(name) || "ENTITY".equals(name)) {
                                SanctionsEntry entry = current.build();
                                if (entry != null) {
                                    entries.add(entry);
                                }
                                current = null;
                            } else {
                                assign(current, name, parent, text.toString().trim());
                            }
                        }
                        text.setLength(0);
                    }
                }
            } finally {
                reader.close();
            }
        } catch (XMLStreamException e) {
            throw new IllegalStateException("UN consolidated list is not valid XML: " + e.getMessage(), e);
        }
        return entries;
    }

    private static void assign(Builder b, String element, String parent, String value) {
        if (value.isEmpty()) {
            return;
        }
        boolean direct = "INDIVIDUAL".equals(parent) || "ENTITY".equals(parent);
        switch (element) {
            case "DATAID" -> {
                if (direct) {
                    b.dataId = value;
                }
            }
            case "REFERENCE_NUMBER" -> {
                if (direct) {
                    b.reference = value;
                }
            }
            case "FIRST_NAME" -> setName(b, 0, value, direct);
            case "SECOND_NAME" -> setName(b, 1, value, direct);
            case "THIRD_NAME" -> setName(b, 2, value, direct);
            case "FOURTH_NAME" -> setName(b, 3, value, direct);
            case "NAME_ORIGINAL_SCRIPT" -> b.aliases.add(value);
            case "ALIAS_NAME" -> {
                if ("INDIVIDUAL_ALIAS".equals(parent) || "ENTITY_ALIAS".equals(parent)) {
                    b.aliases.add(value);
                }
            }
            case "VALUE" -> {
                if ("NATIONALITY".equals(parent)) {
                    b.countries.add(value);
                }
            }
            case "COUNTRY" -> {
                if ("INDIVIDUAL_ADDRESS".equals(parent) || "ENTITY_ADDRESS".equals(parent)) {
                    b.countries.add(value);
                }
            }
            default -> { }
        }
    }

    private static void setName(Builder b, int index, String value, boolean direct) {
        if (direct) {
            b.names[index] = value;
        }
    }

    private static void trySet(XMLInputFactory factory, String property) {
        try {
            factory.setProperty(property, "");
        } catch (IllegalArgumentException ignored) {
            // Not every StAX implementation knows the JAXP access properties; DTDs are off anyway.
        }
    }
}
