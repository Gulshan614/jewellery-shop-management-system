package com.myhourly.jewellery.common;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Swagger UI and the OpenAPI JSON are readable without login, while every API endpoint
 * still requires a token.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SwaggerDocsAccessTest {

    @SuppressWarnings("rawtypes")
    @MockitoBean
    KafkaTemplate kafkaTemplate;

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void openApiJsonIsPublicAndListsTheApi() throws Exception {
        HttpResponse<String> response = send("GET", "/v3/api-docs");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("Jewellery Shop Management API")
                .contains("/api/orders")
                .contains("/api/billing/invoices")
                .contains("/api/payments")
                .contains("bearerAuth");
    }

    @Test
    void swaggerUiPageIsPublic() throws Exception {
        assertThat(send("GET", "/swagger-ui.html").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/swagger-ui/index.html").statusCode()).isEqualTo(200);
    }

    @Test
    void apiEndpointsStillRequireLogin() throws Exception {
        assertThat(send("GET", "/api/orders").statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/customers").statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/admin/audit-logs").statusCode()).isEqualTo(401);
    }

    @Test
    void onlyGetIsOpenedOnTheDocsPaths() throws Exception {
        assertThat(send("POST", "/v3/api-docs").statusCode()).isEqualTo(401);
    }
}
