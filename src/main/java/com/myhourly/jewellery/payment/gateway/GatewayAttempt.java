package com.myhourly.jewellery.payment.gateway;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name="gateway_payment_attempts", indexes=@Index(name="idx_gateway_poll", columnList="state,next_poll"))
public class GatewayAttempt {
    @Id public String id;
    @Column(length=8) public String gatewayMode;
    public Long accountId;
    @Column(nullable=false, unique=true) public Long paymentId;
    @Column(nullable=false) public Long orderId;
    @Column(nullable=false, length=150) public String createdBy;
    @Column(nullable=false, precision=14, scale=2) public BigDecimal amount;
    @Column(unique=true, length=64) public String gatewayOrderId;
    @Column(length=1000) public String checkoutUrl;
    public Instant expiresAt;
    @Column(nullable=false, length=30) public String state = "CREATING";
    public long lastSequence;
    public Instant nextPoll = Instant.now();
    protected GatewayAttempt() {}
}
