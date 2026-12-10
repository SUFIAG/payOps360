package com.payops.aml.domain;

import java.time.LocalDate;

/** The reported customer, from the KYC profile. {@code business} selects from_entity over from_person. */
public record StrSubject(boolean business, String fullName, LocalDate birthDate, String country,
                         String registrationNo) {

    public String firstName() {
        String n = fullName == null ? "" : fullName.trim();
        int i = n.indexOf(' ');
        return i < 0 ? n : n.substring(0, i);
    }

    public String lastName() {
        String n = fullName == null ? "" : fullName.trim();
        int i = n.lastIndexOf(' ');
        return i < 0 ? n : n.substring(i + 1);
    }
}
