package com.payops.payout.domain;

import java.math.BigInteger;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * A validated International Bank Account Number (ISO 13616). Validation checks the
 * characters, the country's registered length where known, the ISO 7064 mod-97-10 check
 * digits and, for Saudi Arabia, the national rules: 24 characters ("SA" + 22) with a numeric
 * two-digit bank code in positions 5-6, mapped to the bank's name for the main Saudi banks.
 *
 * @param value       the IBAN in electronic form (upper case, no spaces)
 * @param countryCode ISO 3166 alpha-2 country of the account
 * @param bankCode    national bank code where this class knows its position (Saudi Arabia), else null
 * @param bankName    the bank's English name when the code is a known Saudi bank, else null
 */
public record Iban(String value, String countryCode, String bankCode, String bankName) {

    /** Registered IBAN lengths (SWIFT IBAN registry) of the countries payouts commonly go to. */
    static final Map<String, Integer> LENGTHS = Map.ofEntries(
            Map.entry("SA", 24), Map.entry("AE", 23), Map.entry("BH", 22), Map.entry("KW", 30),
            Map.entry("QA", 29), Map.entry("OM", 23), Map.entry("JO", 30), Map.entry("EG", 29),
            Map.entry("LB", 28), Map.entry("TR", 26), Map.entry("PK", 24), Map.entry("GB", 22),
            Map.entry("DE", 22), Map.entry("FR", 27), Map.entry("NL", 18), Map.entry("BE", 16),
            Map.entry("ES", 24), Map.entry("IT", 27), Map.entry("CH", 21), Map.entry("IE", 22),
            Map.entry("AT", 20), Map.entry("LU", 20), Map.entry("PT", 25), Map.entry("SE", 24),
            Map.entry("NO", 15), Map.entry("DK", 18), Map.entry("FI", 18), Map.entry("PL", 28));

    private static final BigInteger NINETY_SEVEN = BigInteger.valueOf(97);

    /** Why a string is not a valid IBAN; {@link #code()} is the stable machine-readable code. */
    public enum Problem {
        REQUIRED("IBAN_REQUIRED", "An IBAN is required"),
        INVALID_CHARACTERS("IBAN_INVALID_CHARACTERS", "An IBAN may only contain letters and digits"),
        INVALID_FORMAT("IBAN_INVALID_FORMAT", "An IBAN starts with a two-letter country code and two check digits"),
        INVALID_LENGTH("IBAN_INVALID_LENGTH", "The IBAN has the wrong length for its country"),
        INVALID_BANK_CODE("IBAN_INVALID_BANK_CODE", "A Saudi IBAN has a two-digit bank code in positions 5-6"),
        INVALID_CHECKSUM("IBAN_INVALID_CHECKSUM", "The IBAN check digits are wrong (mod-97 check failed)");

        private final String code;
        private final String message;

        Problem(String code, String message) {
            this.code = code;
            this.message = message;
        }

        public String code() {
            return code;
        }

        public String message() {
            return message;
        }
    }

    /** Thrown by {@link #parse(String)}; HTTP 422 like every domain rule violation. */
    public static class InvalidIbanException extends com.payops.shared.domain.DomainException {

        private final transient Problem problem;

        public InvalidIbanException(Problem problem) {
            super(problem.code(), problem.message());
            this.problem = problem;
        }

        public Problem problem() {
            return problem;
        }
    }

    public static Iban parse(String raw) {
        Optional<Problem> problem = problem(raw);
        if (problem.isPresent()) {
            throw new InvalidIbanException(problem.get());
        }
        String value = normalize(raw);
        String country = value.substring(0, 2);
        if ("SA".equals(country)) {
            String bankCode = value.substring(4, 6);
            return new Iban(value, country, bankCode, SaudiBanks.find(bankCode).map(SaudiBanks.Bank::nameEn)
                    .orElse(null));
        }
        return new Iban(value, country, null, null);
    }

    public static boolean isValid(String raw) {
        return problem(raw).isEmpty();
    }

    /** The first rule {@code raw} breaks, or empty when it is a valid IBAN. */
    public static Optional<Problem> problem(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.of(Problem.REQUIRED);
        }
        String value = normalize(raw);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c >= 'A' && c <= 'Z') && !(c >= '0' && c <= '9')) {
                return Optional.of(Problem.INVALID_CHARACTERS);
            }
        }
        if (value.length() < 4 || !Character.isLetter(value.charAt(0)) || !Character.isLetter(value.charAt(1))
                || !Character.isDigit(value.charAt(2)) || !Character.isDigit(value.charAt(3))) {
            return Optional.of(Problem.INVALID_FORMAT);
        }
        String country = value.substring(0, 2);
        Integer expected = LENGTHS.get(country);
        if (expected != null ? value.length() != expected : value.length() < 15 || value.length() > 34) {
            return Optional.of(Problem.INVALID_LENGTH);
        }
        if ("SA".equals(country) && !(Character.isDigit(value.charAt(4)) && Character.isDigit(value.charAt(5)))) {
            return Optional.of(Problem.INVALID_BANK_CODE);
        }
        if (mod97(value.substring(4) + value.substring(0, 4)) != 1) {
            return Optional.of(Problem.INVALID_CHECKSUM);
        }
        return Optional.empty();
    }

    /** Electronic form: spaces and dashes removed, upper case. */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.replace(" ", "").replace("-", "").replace(" ", "").trim()
                .toUpperCase(Locale.ROOT);
    }

    /** Builds a valid IBAN from a country and BBAN by computing the check digits. */
    public static String withCheckDigits(String country, String bban) {
        String c = country.toUpperCase(Locale.ROOT);
        String b = normalize(bban);
        int check = 98 - mod97(b + c + "00");
        return c + (check < 10 ? "0" : "") + check + b;
    }

    /** Print form in groups of four, e.g. {@code SA03 8000 0000 6080 1016 7519}. */
    public String formatted() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i += 4) {
            if (i > 0) {
                out.append(' ');
            }
            out.append(value, i, Math.min(i + 4, value.length()));
        }
        return out.toString();
    }

    private static int mod97(String rearranged) {
        StringBuilder digits = new StringBuilder(rearranged.length() * 2);
        for (int i = 0; i < rearranged.length(); i++) {
            digits.append(Character.digit(rearranged.charAt(i), 36));
        }
        return new BigInteger(digits.toString()).mod(NINETY_SEVEN).intValue();
    }
}
