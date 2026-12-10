package com.payops.shared.adapter.web;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CsvWriterTest {

    @Test
    void quotesSeparatorsAndNeutralisesFormulas() {
        assertThat(CsvWriter.escape("a,b")).isEqualTo("\"a,b\"");
        assertThat(CsvWriter.escape("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(CsvWriter.escape("=HYPERLINK(\"x\")")).startsWith("\"'=HYPERLINK");
        assertThat(CsvWriter.escape("+966500000000")).isEqualTo("'+966500000000");
        assertThat(CsvWriter.escape(-5)).isEqualTo("-5");
        assertThat(CsvWriter.escape("مدفوعات")).isEqualTo("مدفوعات");
        assertThat(CsvWriter.escape(null)).isEmpty();
    }
}
