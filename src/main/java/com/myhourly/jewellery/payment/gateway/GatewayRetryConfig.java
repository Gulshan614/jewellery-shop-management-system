package com.myhourly.jewellery.payment.gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name="payment.gateway.enabled",havingValue="true")
public class GatewayRetryConfig {
    private final GatewayPaymentService service;
    public GatewayRetryConfig(GatewayPaymentService service) { this.service=service; }
    @Scheduled(fixedDelayString="${payment.gateway.reconcile-delay-ms:60000}", initialDelayString="${payment.gateway.reconcile-delay-ms:60000}")
    void retry() { service.retryDue(); }
}
