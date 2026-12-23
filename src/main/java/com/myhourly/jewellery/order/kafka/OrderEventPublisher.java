package com.myhourly.jewellery.order.kafka;

import com.myhourly.jewellery.order.event.OrderStockEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends order stock events to Kafka only AFTER the order's database transaction commits, so
 * listeners never see a status change that was rolled back.
 * Stock itself is already moved inside that transaction (OrderService calls InventoryService
 * directly); inventory's own listener skips these events as already processed. If the app stops
 * between commit and send, only this notification is lost, not the stock change.
 */
@Component
public class OrderEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderEventPublisher.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;
    private final String topic;

    public OrderEventPublisher(KafkaTemplate<String, String> kafkaTemplate,
                               JsonMapper jsonMapper,
                               @Value("${order.kafka.events-topic:order-events}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.jsonMapper = jsonMapper;
        this.topic = topic;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderStockEvent(OrderStockEvent event) {
        String json;
        try {
            json = jsonMapper.writeValueAsString(event);
        } catch (JacksonException e) {
            log.error("Could not serialize {} for order {}", event.eventType(), event.orderId(), e);
            return;
        }
        // Key = order number, so all events of one order stay in order on the topic.
        var future = kafkaTemplate.send(topic, event.orderId(), json);
        if (future != null) {
            future.whenComplete((result, error) -> {
                if (error != null) {
                    log.error("Failed to publish {} for order {}; stock was not updated",
                            event.eventType(), event.orderId(), error);
                } else {
                    log.info("Published {} for order {}", event.eventType(), event.orderId());
                }
            });
        }
    }
}
