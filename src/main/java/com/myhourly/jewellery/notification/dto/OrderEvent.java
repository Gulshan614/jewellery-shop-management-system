package com.myhourly.jewellery.notification.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The part of the Order module's event (topic order-events) that notifications need.
 * The Order module publishes snake_case JSON; order_id is the order NUMBER (for example
 * ORD-20261224-0001), not the database id. Unknown fields are ignored.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class OrderEvent {

	public static final String ORDER_CONFIRMED = "OrderConfirmed";
	public static final String ORDER_CANCELLED = "OrderCancelled";

	@JsonProperty("event_id")
	private String eventId;

	@JsonProperty("event_type")
	private String eventType;

	@JsonProperty("order_id")
	private String orderNumber;

	@JsonProperty("occurred_at")
	private String occurredAt;
}
