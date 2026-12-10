package com.payops.payout.domain;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Saudi bank codes (positions 5-6 of a Saudi IBAN) of the main banks licensed by SAMA. Codes of
 * banks that merged (Samba into SNB, Alawwal into SAB) still appear on existing accounts and map
 * to the surviving bank.
 */
public final class SaudiBanks {

    public record Bank(String code, String nameEn, String nameAr) {
    }

    private static final Map<String, Bank> BANKS = new TreeMap<>();

    static {
        add("05", "Alinma Bank", "مصرف الإنماء");
        add("10", "Saudi National Bank", "البنك الأهلي السعودي");
        add("15", "Bank AlBilad", "بنك البلاد");
        add("20", "Riyad Bank", "بنك الرياض");
        add("30", "Arab National Bank", "البنك العربي الوطني");
        add("40", "Saudi National Bank (ex-Samba)", "البنك الأهلي السعودي (سامبا سابقاً)");
        add("45", "Saudi Awwal Bank", "البنك السعودي الأول");
        add("50", "Saudi Awwal Bank (ex-Alawwal)", "البنك السعودي الأول (الأول سابقاً)");
        add("55", "Banque Saudi Fransi", "البنك السعودي الفرنسي");
        add("60", "Bank AlJazira", "بنك الجزيرة");
        add("65", "Saudi Investment Bank", "البنك السعودي للاستثمار");
        add("71", "National Bank of Bahrain", "بنك البحرين الوطني");
        add("75", "National Bank of Kuwait", "بنك الكويت الوطني");
        add("76", "Bank Muscat", "بنك مسقط");
        add("80", "Al Rajhi Bank", "مصرف الراجحي");
        add("85", "BNP Paribas", "بي إن بي باريبا");
        add("90", "Gulf International Bank", "بنك الخليج الدولي");
        add("95", "Emirates NBD", "بنك الإمارات دبي الوطني");
    }

    private SaudiBanks() {
    }

    private static void add(String code, String en, String ar) {
        BANKS.put(code, new Bank(code, en, ar));
    }

    public static Optional<Bank> find(String code) {
        return Optional.ofNullable(code == null ? null : BANKS.get(code));
    }

    public static Collection<Bank> all() {
        return BANKS.values();
    }
}
