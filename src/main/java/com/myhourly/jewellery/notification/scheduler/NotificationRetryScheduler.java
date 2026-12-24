
package com.myhourly.jewellery.notification.scheduler;

import java.time.LocalDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.myhourly.jewellery.notification.entity.Notification;
import com.myhourly.jewellery.notification.repository.NotificationRepository;
import com.myhourly.jewellery.notification.service.EmailDeliveryService;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
    name = "app.notification.email-enabled",
    havingValue = "true"
)
public class NotificationRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetryScheduler.class);
    private static final int MAX_ATTEMPTS = 3;

    private final NotificationRepository notificationRepository;
    private final EmailDeliveryService emailDeliveryService;

    @Scheduled(fixedDelayString = "${app.notification.retry-delay-ms:30000}")
    public void retryPendingNotifications() {

        List<Notification> pending =
            notificationRepository
                .findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(
                    List.of("CREATED", "RETRY_PENDING"),
                    LocalDateTime.now()
                );

        for (Notification notification : pending) {
            delivery(notification);
        }
    }

    private void delivery(Notification notification) {

        notification.setAttemptCount(notification.getAttemptCount() + 1);

        try {
            emailDeliveryService.send(
                notification.getRecipient(),
                notification.getType(),
                notification.getMessage()
            );

            notification.setStatus("SENT");
            notification.setSentAt(LocalDateTime.now());
            notification.setLastError(null);
            notification.setNextAttemptAt(null);

            log.info("Email sent for notification {}", notification.getId());

        } catch (Exception e) {

            String error = e.getMessage();

            if (error == null || error.isBlank()) {
                error = e.getClass().getSimpleName();
            }

            notification.setLastError(
                error.substring(0, Math.min(error.length(), 2000))
            );

            if (notification.getAttemptCount() >= MAX_ATTEMPTS) {

                notification.setStatus("FAILED");
                notification.setNextAttemptAt(null);

                log.error("Email delivery permanently failed for notification {} after {} attempts", notification.getId(), notification.getAttemptCount());

            } else {

                notification.setStatus("RETRY_PENDING");

                long delaySeconds = Math.min(
                    30L * (1L << (notification.getAttemptCount() - 1)),
                    3600L
                );

                notification.setNextAttemptAt(
                    LocalDateTime.now().plusSeconds(delaySeconds)
                );

                log.warn("Email failed; retry scheduled for notification {}", notification.getId());
            }
        }

        notificationRepository.save(notification);
    }
}
