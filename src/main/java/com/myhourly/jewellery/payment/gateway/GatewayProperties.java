package com.myhourly.jewellery.payment.gateway;

import java.net.URI;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public record GatewayProperties(
        @Value("${payment.gateway.enabled:false}") boolean enabled,
        @Value("${payment.gateway.base-url:http://127.0.0.1:8090}") String baseUrl,
        @Value("${payment.gateway.api-key:}") String apiKey,
        @Value("${payment.gateway.api-secret:}") String apiSecret,
        @Value("${payment.gateway.webhook-secret:}") String webhookSecret,
        @Value("${payment.gateway.mode:sandbox}") String mode,
        @Value("${payment.gateway.account-id:0}") long accountId,
        @Value("${payment.gateway.live-catalog:}") String liveCatalog) {
    public boolean live() { return "live".equals(mode); }
    @Override public String toString() { return "GatewayProperties[mode=" + mode + ", enabled=" + enabled + "]"; }

    public void requireEnabled() {
        if (!enabled) throw new com.myhourly.jewellery.common.exception.BusinessValidationException("Payment gateway is disabled");
    }

    @Component
    static class GatewayGuard implements org.springframework.beans.factory.InitializingBean {
        private final GatewayProperties config;
        private final DataSource source;
        GatewayGuard(GatewayProperties config, DataSource source) { this.config = config; this.source = source; }
        @Override public void afterPropertiesSet() throws Exception {
            if (!config.enabled()) return;
            if (config.live()) {
                if (!config.apiKey().matches("key_[A-Za-z0-9]{24}")
                        || !config.apiSecret().matches("sec_[A-Za-z0-9]{40}")
                        || !config.webhookSecret().matches("whsec_[A-Za-z0-9]{40}")
                        || config.accountId() <= 0 || config.liveCatalog().isBlank()
                        || config.liveCatalog().toLowerCase(java.util.Locale.ROOT).startsWith("jms_gateway_sandbox")) {
                    throw new IllegalStateException("Live gateway requires dedicated credentials, account and explicit shop catalog");
                }
            } else if (!"sandbox".equals(config.mode()) || !config.apiKey().startsWith("test_key_") || !config.apiSecret().startsWith("test_sec_")
                    || !config.webhookSecret().startsWith("test_whsec_") || config.webhookSecret().length() < 32) {
                throw new IllegalStateException("Only sandbox API credentials and a dedicated sandbox webhook secret are accepted");
            }
            URI uri = URI.create(config.baseUrl());
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !(uri.getScheme().equals("https") || (!config.live() && uri.getScheme().equals("http")
                    && java.util.Set.of("localhost", "127.0.0.1", "::1").contains(uri.getHost())))) {
                throw new IllegalStateException("Gateway URL must use HTTPS, or HTTP on loopback for local development");
            }
            try (var connection = source.getConnection()) {
                String url = connection.getMetaData().getURL();
                String catalog = connection.getCatalog();
                if (config.live()) {
                    if (!url.startsWith("jdbc:mysql:") || !config.liveCatalog().equals(catalog)) {
                        throw new IllegalStateException("Live gateway database mismatch");
                    }
                } else if (!url.startsWith("jdbc:h2:mem:")
                        && !url.equals("jdbc:h2:file:./.local/payment-gateway/jms_gateway_sandbox_desk_v2")
                        && (catalog == null || !catalog.startsWith("jms_gateway_sandbox"))) {
                    throw new IllegalStateException("Sandbox gateway requires an isolated jms_gateway_sandbox* database; never use the shop database");
                }
            }
        }
    }
}
