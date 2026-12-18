package com.myhourly.jewellery.order.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class OrderKafkaConfig {

    /** Created on startup if it does not exist (fine for development). Inventory consumes this topic. */
    @Bean
    public NewTopic orderEventsTopic(@Value("${order.kafka.events-topic:order-events}") String name) {
        return TopicBuilder.name(name).partitions(1).replicas(1).build();
    }
}
