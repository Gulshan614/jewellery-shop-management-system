package com.myhourly.jewellery.payment.gateway;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name="gateway_webhook_events", indexes=@Index(name="idx_gateway_retry", columnList="processed,next_try"))
public class GatewayEvent {
    @Id @Column(length=64) public String id;
    @Column(nullable=false, length=36) public String attemptId;
    @Column(nullable=false, columnDefinition="LONGTEXT") public String payload;
    @Column(nullable=false) public boolean processed;
    @Column(nullable=false) public Instant receivedAt = Instant.now();
    public Instant nextTry = Instant.now();
    public int attempts;
    @Column(length=100) public String lastError;
    protected GatewayEvent() {}
}
