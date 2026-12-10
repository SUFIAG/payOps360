package com.payops.it;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps infra/modules/environment/observability.tf honest: every metric the ADOT collector
 * forwards, every EMF dimension, and every metric an alarm or the dashboard reads in the
 * PayOps360 namespace must exist, with those labels, in a real /actuator/prometheus scrape.
 * <p>
 * {@code payops_ratelimit_fallback_total} only exists when Redis is enabled (it counts Redis
 * failures), so it is checked by name only; {@code RateLimiterTest} covers the counter itself.
 */
class ObservabilityContractIT extends IntegrationTestBase {

    private static final Path TERRAFORM = Path.of("..", "infra", "modules", "environment", "observability.tf");
    private static final Set<String> REDIS_ONLY = Set.of("payops_ratelimit_fallback_total");
    private static final Pattern METRIC_NAME = Pattern.compile("^[a-z_][a-z0-9_]*$");

    private static String terraform;

    @BeforeAll
    static void readTerraform() throws IOException {
        terraform = Files.readString(TERRAFORM);
    }

    @Test
    void curatedMetricsExistInTheScrape() {
        String scrape = scrape();
        for (String name : curatedMetrics()) {
            assertThat(name).matches(METRIC_NAME);
            if (!REDIS_ONLY.contains(name)) {
                assertThat(scrape).as("metric %s in /actuator/prometheus", name).containsPattern("(?m)^" + name + "\\{");
            }
        }
    }

    @Test
    void emfDimensionsAreLabelsOfTheirMetrics() {
        String scrape = scrape();
        Matcher declaration = Pattern.compile(
                "dimensions = \\[\\[([^]]*)]],\\s*metric_name_selectors = \\[([^]]*)]").matcher(terraform);
        int declarations = 0;
        while (declaration.find()) {
            declarations++;
            List<String> dimensions = quoted(declaration.group(1));
            for (String selector : quoted(declaration.group(2))) {
                String name = selector.replace("^", "").replace("$", "");
                assertThat(curatedMetrics()).as("EMF selector %s is forwarded by the filter", name).contains(name);
                if (REDIS_ONLY.contains(name)) {
                    continue;
                }
                Matcher series = Pattern.compile("(?m)^" + name + "\\{([^}]*)}").matcher(scrape);
                assertThat(series.find()).as("series of %s", name).isTrue();
                for (String dimension : dimensions) {
                    assertThat(series.group(1)).as("label %s on %s", dimension, name).contains(dimension + "=\"");
                }
            }
        }
        assertThat(declarations).isGreaterThanOrEqualTo(3);
    }

    @Test
    void alarmsAndDashboardOnlyReadForwardedMetrics() {
        Set<String> read = new LinkedHashSet<>();
        Matcher alarm = Pattern.compile("metric\\s*=\\s*\"([a-z0-9_]+)\"").matcher(terraform);
        while (alarm.find()) {
            read.add(alarm.group(1));
        }
        Matcher widget = Pattern.compile("\\[local\\.metrics_namespace, \"([a-z0-9_]+)\"").matcher(terraform);
        while (widget.find()) {
            read.add(widget.group(1));
        }
        Matcher shorthand = Pattern.compile("\\[\"\\.\", \"([a-z0-9_]+)\"").matcher(terraform);
        while (shorthand.find()) {
            read.add(shorthand.group(1));
        }
        assertThat(read).isNotEmpty();
        assertThat(curatedMetrics()).containsAll(read);
    }

    @Test
    void alertedSeriesExistBeforeTheFirstEvent() {
        String scrape = scrape();
        for (String series : List.of(
                "payops_audit_events_total\\{action=\"TOKEN_REUSE_DETECTED\",[^}]*outcome=\"DENIED\"",
                "payops_audit_events_total\\{action=\"EMAIL_UNAVAILABLE\",[^}]*outcome=\"FAILURE\"",
                "payops_recon_jobs_total\\{[^}]*outcome=\"failed\"")) {
            assertThat(scrape).containsPattern("(?m)^" + series);
        }
    }

    private String scrape() {
        Response response = get("/actuator/prometheus", null);
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }

    private static List<String> curatedMetrics() {
        Matcher block = Pattern.compile("curated_metrics = \\[([^]]*)]").matcher(terraform);
        assertThat(block.find()).as("curated_metrics in %s", TERRAFORM).isTrue();
        List<String> names = quoted(block.group(1));
        assertThat(names).isNotEmpty();
        return names;
    }

    private static List<String> quoted(String text) {
        List<String> values = new ArrayList<>();
        Matcher matcher = Pattern.compile("\"([^\"]+)\"").matcher(text);
        while (matcher.find()) {
            values.add(matcher.group(1));
        }
        return values;
    }
}
