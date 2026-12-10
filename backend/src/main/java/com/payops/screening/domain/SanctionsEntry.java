package com.payops.screening.domain;

import java.util.List;

/**
 * One designated person, organisation or vessel of a sanctions list.
 *
 * @param listRef   the list's own identifier (OFAC ent_num, UN reference number)
 * @param aliases   alternative spellings, including names in original script when the list has them
 * @param countries nationality or address countries as the list states them (free text)
 */
public record SanctionsEntry(ListSource listSource, String listRef, EntryType entryType, String primaryName,
                             List<String> aliases, List<String> countries) {

    public SanctionsEntry {
        if (listSource == null || !listSource.isList()) {
            throw new IllegalArgumentException("A sanctions entry needs a list source");
        }
        if (primaryName == null || primaryName.isBlank()) {
            throw new IllegalArgumentException("A sanctions entry needs a name");
        }
        entryType = entryType == null ? EntryType.OTHER : entryType;
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        countries = countries == null ? List.of() : List.copyOf(countries);
    }

    /** Primary name first, then every alias. */
    public List<String> allNames() {
        java.util.ArrayList<String> names = new java.util.ArrayList<>(aliases.size() + 1);
        names.add(primaryName);
        names.addAll(aliases);
        return names;
    }
}
