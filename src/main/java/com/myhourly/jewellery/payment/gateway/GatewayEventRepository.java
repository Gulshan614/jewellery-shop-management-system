package com.myhourly.jewellery.payment.gateway;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GatewayEventRepository extends JpaRepository<GatewayEvent, String> {
    @org.springframework.data.jpa.repository.Query("select e.attemptId from GatewayEvent e where e.id=:id")
    String attemptIdFor(String id);
    List<GatewayEvent> findTop20ByProcessedFalseAndNextTryBeforeOrderByNextTryAsc(Instant now);
}
