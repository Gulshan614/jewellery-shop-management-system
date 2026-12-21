package com.myhourly.jewellery.payment.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class GatewayClient {
    private final GatewayProperties config;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    public GatewayClient(GatewayProperties config, ObjectMapper json) { this.config=config; this.json=json; }
    public JsonNode lookup(String reference) { return call("GET", reference, null); }
    public JsonNode create(GatewayAttempt attempt) {
        var result = lookup(attempt.id);
        if (result != null) return result;
        Map<String,Object> body = new java.util.LinkedHashMap<>();
        body.put("amount", attempt.amount.toPlainString());
        body.put("client_order_id", attempt.id);
        if (config.live()) body.put("payment_account_id", config.accountId());
        try { return call("POST", "", json.writeValueAsString(body)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException ex) { throw new IllegalStateException(ex); }
    }
    private JsonNode call(String method, String reference, String body) {
        config.requireEnabled();
        try {
            String base = config.baseUrl().replaceAll("/+$", "");
            var request = HttpRequest.newBuilder(URI.create(base + "/api/v1/orders" + (reference.isEmpty()?"":"/"+reference)))
                    .timeout(Duration.ofSeconds(10)).header("X-Api-Key", config.apiKey())
                    .header("X-Api-Secret", config.apiSecret()).header("Accept", "application/json");
            if (body == null) request.GET(); else request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()==404 && method.equals("GET")) return null;
            if (response.statusCode()<200 || response.statusCode()>=300) throw unavailable();
            var node = json.readTree(response.body());
            if (!node.path("success").asBoolean() || !node.path("data").isObject()) throw unavailable();
            return node.get("data");
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw unavailable(); }
        catch (java.io.IOException | IllegalArgumentException ex) { throw unavailable(); }
    }
    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Gateway unavailable; retry the same requestId or reconcile the existing attempt");
    }
}
