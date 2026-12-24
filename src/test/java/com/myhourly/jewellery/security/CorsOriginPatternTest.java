package com.myhourly.jewellery.security;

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

/** CORS_ALLOWED_ORIGINS accepts exact URLs and patterns such as https://*.vercel.app. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.cors.allowed-origins=https://*.vercel.app, http://localhost:3000")
@ActiveProfiles("test")
class CorsOriginPatternTest {

    @SuppressWarnings("rawtypes")
    @MockitoBean
    KafkaTemplate kafkaTemplate;

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> preflight(String origin) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/orders"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void vercelProductionAndPreviewUrlsAreAllowed() throws Exception {
        for (String origin : new String[] {"https://jewellery-shop.vercel.app",
                "https://jewellery-shop-git-feature-x-team.vercel.app"}) {
            HttpResponse<String> response = preflight(origin);
            assertThat(response.statusCode()).as(origin).isEqualTo(200);
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(origin);
        }
    }

    @Test
    void exactLocalOriginIsStillAllowed() throws Exception {
        HttpResponse<String> response = preflight("http://localhost:3000");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue("http://localhost:3000");
    }

    @Test
    void otherWebsitesAreBlocked() throws Exception {
        for (String origin : new String[] {"https://evil.example.com", "http://jewellery-shop.vercel.app",
                "https://vercel.app.evil.com"}) {
            HttpResponse<String> response = preflight(origin);
            assertThat(response.statusCode()).as(origin).isEqualTo(403);
            assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).as(origin).isEmpty();
        }
    }
}
