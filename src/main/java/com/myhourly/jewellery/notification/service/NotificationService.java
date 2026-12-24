package com.myhourly.jewellery.notification.service;


import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.myhourly.jewellery.common.exception.ResourceNotFoundException;
import org.springframework.dao.DataIntegrityViolationException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.myhourly.jewellery.notification.dto.NotificationRequest;
import com.myhourly.jewellery.notification.entity.Notification;
import com.myhourly.jewellery.notification.repository.NotificationRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class NotificationService {

	private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

	private final NotificationRepository notificationRepository;

	/**
	 * Saves a notification for a Kafka event. The event ID is unique, so the same event delivered
	 * twice (Kafka redelivery) creates only one notification.
	 *
	 * @return true if a notification was created, false if the event was already processed
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public boolean createFromEvent(
			String eventId,
			String recipient,
			String type,
			String message) {

		if (eventId == null || eventId.isBlank()) {
			throw new IllegalArgumentException("Event ID is required");
		}

		// 1. Check whether the event was already processed
		if (notificationRepository.existsByEventId(eventId)) {
			log.info("Duplicate event skipped: {}", eventId);
			return false;
		}

		// 2. Prepare the notification
		Notification notification = new Notification();
		notification.setEventId(eventId);
		notification.setRecipient(recipient);
		notification.setType(type);
		notification.setMessage(message);
		notification.setStatus("CREATED");
		notification.setAttemptCount(0);

		try {
			// Save notification only once
			Notification saved = notificationRepository.saveAndFlush(notification);
			log.info("Notification {} ({}) created for event {}", saved.getId(), saved.getType(), eventId);
			return true;
		} catch (DataIntegrityViolationException exception) {
			if (notificationRepository.existsByEventId(eventId)) {
				log.info("Concurrent duplicate event skipped: {}", eventId);
				return false;
			}
			throw exception;
		}
	}

	@Transactional
	public Notification create(String recipient, String type, String message) {
		Notification notification = new Notification();
		notification.setRecipient(recipient);
		notification.setType(type);
		notification.setMessage(message);
		notification.setStatus("CREATED");
		Notification saved = notificationRepository.save(notification);
		log.info("Notification {} ({}) created manually", saved.getId(), saved.getType());
		return saved;
	}

	public Notification createManual(NotificationRequest request) {
		return create(request.getRecipient(),
				request.getType(),
				request.getMessage());
	}

	public List<Notification> getAll() {
		return notificationRepository.findAllByOrderByCreatedAtDesc();
	}

	public Notification getById(Long id) {
		return notificationRepository.findById(id).orElseThrow(() ->
				new ResourceNotFoundException("Notification not found: " + id));
	}

	public List<Notification> getByRecipient(String recipient) {
		return notificationRepository.findByRecipientOrderByCreatedAtDesc(recipient);
	}

	public List<Notification> getByType(String type) {
		return notificationRepository.findByTypeOrderByCreatedAtDesc(type);
	}
}
