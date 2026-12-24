package com.myhourly.jewellery.notification.scheduler;

import com.myhourly.jewellery.notification.entity.Notification;
import com.myhourly.jewellery.notification.repository.NotificationRepository;
import com.myhourly.jewellery.notification.service.EmailDeliveryService;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationRetrySchedulerTest {

    private NotificationRepository repository;
    private EmailDeliveryService email;
    private NotificationRetryScheduler scheduler;
    private Notification notification;

    @BeforeEach
    void setUp() {
        repository = mock(NotificationRepository.class);
        email = mock(EmailDeliveryService.class);
        scheduler = new NotificationRetryScheduler(repository, email);
        notification = new Notification();
        notification.setId(1L);
        notification.setRecipient("anita@example.com");
        notification.setType("ORDER_CONFIRMED");
        notification.setMessage("Your order is confirmed.");
        notification.setStatus("CREATED");
        when(repository.findTop20ByStatusInAndNextAttemptAtLessThanEqualOrderByCreatedAtAsc(anyList(), any()))
                .thenReturn(List.of(notification));
    }

    @Test
    void successfulEmailMarksTheNotificationSent() {
        scheduler.retryPendingNotifications();

        assertThat(notification.getStatus()).isEqualTo("SENT");
        assertThat(notification.getAttemptCount()).isEqualTo(1);
        assertThat(notification.getSentAt()).isNotNull();
        assertThat(notification.getNextAttemptAt()).isNull();
    }

    @Test
    void failedEmailIsRetriedLaterThenMarkedFailedAfterThreeAttempts() {
        doThrow(new MailSendException("SMTP down")).when(email).send(any(), any(), any());

        scheduler.retryPendingNotifications();
        assertThat(notification.getStatus()).isEqualTo("RETRY_PENDING");
        assertThat(notification.getAttemptCount()).isEqualTo(1);
        assertThat(notification.getLastError()).contains("SMTP down");
        assertThat(notification.getNextAttemptAt()).isAfter(LocalDateTime.now().plusSeconds(20));

        scheduler.retryPendingNotifications();
        assertThat(notification.getStatus()).isEqualTo("RETRY_PENDING");

        scheduler.retryPendingNotifications();
        assertThat(notification.getStatus()).isEqualTo("FAILED");
        assertThat(notification.getAttemptCount()).isEqualTo(3);
        assertThat(notification.getNextAttemptAt()).isNull();
    }
}
