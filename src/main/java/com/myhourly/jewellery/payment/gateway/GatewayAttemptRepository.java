package com.myhourly.jewellery.payment.gateway;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;

public interface GatewayAttemptRepository extends JpaRepository<GatewayAttempt, String> {
    List<GatewayAttempt> findByStateInOrderByPaymentIdAsc(List<String> states, org.springframework.data.domain.Pageable page);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from GatewayAttempt a where a.id = :id")
    Optional<GatewayAttempt> lock(String id);
    List<GatewayAttempt> findTop20ByStateInAndNextPollBeforeOrderByNextPollAsc(List<String> states, Instant now);
}
