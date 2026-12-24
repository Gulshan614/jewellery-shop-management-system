package com.myhourly.jewellery.notification.controller;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.myhourly.jewellery.notification.dto.NotificationRequest;
import com.myhourly.jewellery.notification.entity.Notification;
import com.myhourly.jewellery.notification.service.NotificationService;

import lombok.RequiredArgsConstructor;

/**
 * Notification history and manual notifications. Admin only: notifications hold customer emails.
 * Order and low-stock notifications are created from Kafka events, not through this API.
 */
@RestController
@RequestMapping("/api/notifications")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
@Validated
public class NotificationController {

	private final NotificationService notificationService;

	@PostMapping
	@ResponseStatus(code = HttpStatus.CREATED)
	public Notification create(@Valid @RequestBody NotificationRequest notification) {
		return notificationService.createManual(notification);
	}

	@GetMapping
	public List<Notification> getAll() {
		return notificationService.getAll();
	}

	@GetMapping("/{id}")
	public Notification getById(@PathVariable Long id) {
		return notificationService.getById(id);
	}

	@GetMapping("/recipient")
	public List<Notification> getByRecipient(@RequestParam
			@NotBlank(message = "Email is required")
			@Email(message = "Please provide a valid email address") String email) {
		return notificationService.getByRecipient(email);
	}

	@GetMapping("/type")
	public List<Notification> getByType(@RequestParam
			@NotBlank(message = "Notification type is required") String type) {
		return notificationService.getByType(type);
	}
}
