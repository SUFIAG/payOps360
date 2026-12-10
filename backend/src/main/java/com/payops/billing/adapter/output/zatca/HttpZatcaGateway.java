package com.payops.billing.adapter.output.zatca;

import com.payops.billing.adapter.config.ZatcaProperties;
import com.payops.billing.application.port.output.ZatcaGateway;
import com.payops.billing.domain.ZatcaEnvironment;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** FATOORA REST API (version V2). */
@Slf4j
@Component
class HttpZatcaGateway implements ZatcaGateway {

    private final ZatcaProperties properties;
    private final ObjectMapper json;
    private final HttpClient http;

    HttpZatcaGateway(ZatcaProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public Csid complianceCsid(ZatcaEnvironment environment, String csr, String otp) {
        ObjectNode body = json.createObjectNode().put("csr", csr);
        HttpResponse<String> r = send(environment, "/compliance", null, null, body, "OTP", otp);
        return csid(r, "compliance CSID");
    }

    @Override
    public Result complianceCheck(ZatcaEnvironment environment, String token, String secret, String invoiceHash,
                                  String uuid, String xml) {
        return result(send(environment, "/compliance/invoices", token, secret, invoice(invoiceHash, uuid, xml)), null);
    }

    @Override
    public Csid productionCsid(ZatcaEnvironment environment, String token, String secret, String complianceRequestId) {
        ObjectNode body = json.createObjectNode().put("compliance_request_id", complianceRequestId);
        return csid(send(environment, "/production/csids", token, secret, body), "production CSID");
    }

    @Override
    public Result clear(ZatcaEnvironment environment, String token, String secret, String invoiceHash, String uuid,
                        String xml) {
        return result(send(environment, "/invoices/clearance/single", token, secret, invoice(invoiceHash, uuid, xml),
                "Clearance-Status", "1"), "clearedInvoice");
    }

    @Override
    public Result report(ZatcaEnvironment environment, String token, String secret, String invoiceHash, String uuid,
                         String xml) {
        return result(send(environment, "/invoices/reporting/single", token, secret, invoice(invoiceHash, uuid, xml),
                "Clearance-Status", "0"), null);
    }

    private ObjectNode invoice(String hash, String uuid, String xml) {
        return json.createObjectNode().put("invoiceHash", hash).put("uuid", uuid)
                .put("invoice", Base64.getEncoder().encodeToString(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private Csid csid(HttpResponse<String> r, String what) {
        JsonNode body = read(r.body());
        if (r.statusCode() / 100 != 2 || body == null || text(body, "binarySecurityToken") == null) {
            throw new IllegalStateException("ZATCA refused the " + what + " request (HTTP " + r.statusCode() + ")"
                    + errors(body).stream().findFirst().map(e -> ": " + e).orElse(""));
        }
        String token = text(body, "binarySecurityToken");
        String certificate = new String(Base64.getDecoder().decode(token), StandardCharsets.US_ASCII);
        Object requestId = body.get("requestID") == null ? null : body.get("requestID").asString();
        return new Csid(requestId == null ? null : requestId.toString(), token, text(body, "secret"), certificate);
    }

    private Result result(HttpResponse<String> r, String clearedField) {
        JsonNode body = read(r.body());
        int s = r.statusCode();
        if (s == 303) {
            return new Result(Outcome.CLEARANCE_OFF, null, List.of(), List.of());
        }
        if (s == 429 || s >= 500) {
            return new Result(Outcome.RETRY, null, List.of(), List.of("HTTP " + s));
        }
        String cleared = null;
        if (clearedField != null && body != null && text(body, clearedField) != null) {
            cleared = new String(Base64.getDecoder().decode(text(body, clearedField)), StandardCharsets.UTF_8);
        }
        List<String> warnings = messages(body, "warningMessages");
        List<String> errors = errors(body);
        if (s / 100 != 2) {
            return new Result(Outcome.REJECTED, null, warnings, errors.isEmpty() ? List.of("HTTP " + s) : errors);
        }
        if (!errors.isEmpty()) {
            return new Result(Outcome.REJECTED, null, warnings, errors);
        }
        return new Result(s == 202 || !warnings.isEmpty() ? Outcome.ACCEPTED_WITH_WARNINGS : Outcome.ACCEPTED, cleared,
                warnings, List.of());
    }

    private List<String> errors(JsonNode body) {
        List<String> out = messages(body, "errorMessages");
        if (out.isEmpty() && body != null && body.get("errors") != null && body.get("errors").isArray()) {
            body.get("errors").forEach(e -> out.add(e.isString() ? e.asString() : e.toString()));
        }
        return out;
    }

    private static List<String> messages(JsonNode body, String field) {
        List<String> out = new ArrayList<>();
        JsonNode results = body == null ? null : body.get("validationResults");
        JsonNode list = results == null ? null : results.get(field);
        if (list != null && list.isArray()) {
            for (JsonNode m : list) {
                String code = text(m, "code");
                String message = text(m, "message");
                out.add((code == null ? "" : code + ": ") + (message == null ? "" : message));
            }
        }
        return out;
    }

    private HttpResponse<String> send(ZatcaEnvironment environment, String path, String token, String secret,
                                      ObjectNode body, String... headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(properties.baseUrl(environment) + path))
                .timeout(properties.timeout())
                .header("Accept", "application/json").header("Accept-Language", "en").header("Accept-Version", "V2")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (token != null) {
            b.header("Authorization", "Basic " + Base64.getEncoder()
                    .encodeToString((token + ":" + secret).getBytes(StandardCharsets.UTF_8)));
        }
        for (int i = 0; i + 1 < headers.length; i += 2) {
            b.header(headers[i], headers[i + 1]);
        }
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            log.warn("ZATCA call {} failed: {}", path, e.getClass().getSimpleName());
            return new FailedResponse();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new FailedResponse();
        }
    }

    private JsonNode read(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return v == null || v.isNull() || !v.isValueNode() ? null : v.asString();
    }

    /** Stands for a call that never got an answer: treated like a 503 (retried later). */
    private static final class FailedResponse implements HttpResponse<String> {
        public int statusCode() { return 503; }
        public HttpRequest request() { return null; }
        public java.util.Optional<HttpResponse<String>> previousResponse() { return java.util.Optional.empty(); }
        public java.net.http.HttpHeaders headers() { return java.net.http.HttpHeaders.of(java.util.Map.of(), (a, c) -> true); }
        public String body() { return null; }
        public java.util.Optional<javax.net.ssl.SSLSession> sslSession() { return java.util.Optional.empty(); }
        public URI uri() { return null; }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }
}
