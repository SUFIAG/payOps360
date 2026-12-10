package com.payops.fraud.domain;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** Local currency of a country (ISO 3166 alpha-2 to ISO 4217), for the CURRENCY_MISMATCH rule. */
public final class CountryCurrencies {

    private static final Map<String, String> LOCAL = new HashMap<>();

    static {
        put("SAR", "SA");
        put("AED", "AE");
        put("KWD", "KW");
        put("BHD", "BH");
        put("QAR", "QA");
        put("OMR", "OM");
        put("EGP", "EG");
        put("JOD", "JO");
        put("LBP", "LB");
        put("IQD", "IQ");
        put("MAD", "MA");
        put("TND", "TN");
        put("DZD", "DZ");
        put("TRY", "TR");
        put("PKR", "PK");
        put("INR", "IN");
        put("BDT", "BD");
        put("LKR", "LK");
        put("PHP", "PH");
        put("IDR", "ID");
        put("MYR", "MY");
        put("SGD", "SG");
        put("CNY", "CN");
        put("HKD", "HK");
        put("JPY", "JP");
        put("KRW", "KR");
        put("AUD", "AU");
        put("NZD", "NZ");
        put("USD", "US", "EC", "SV", "PA");
        put("CAD", "CA");
        put("MXN", "MX");
        put("BRL", "BR");
        put("GBP", "GB");
        put("CHF", "CH", "LI");
        put("SEK", "SE");
        put("NOK", "NO");
        put("DKK", "DK");
        put("PLN", "PL");
        put("CZK", "CZ");
        put("HUF", "HU");
        put("RON", "RO");
        put("ZAR", "ZA");
        put("NGN", "NG");
        put("KES", "KE");
        put("EUR", "AT", "BE", "CY", "DE", "EE", "ES", "FI", "FR", "GR", "HR", "IE", "IT", "LT", "LU", "LV", "MT",
                "NL", "PT", "SI", "SK");
    }

    private CountryCurrencies() {
    }

    private static void put(String currency, String... countries) {
        for (String country : countries) {
            LOCAL.put(country, currency);
        }
    }

    /** The local currency of {@code country}, empty when unknown. */
    public static Optional<String> localCurrency(String country) {
        return country == null ? Optional.empty() : Optional.ofNullable(LOCAL.get(country));
    }
}
