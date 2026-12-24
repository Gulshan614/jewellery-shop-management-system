package com.myhourly.jewellery.order.mapper;

import com.myhourly.jewellery.order.dto.OrderItemResponse;
import com.myhourly.jewellery.order.dto.OrderResponse;
import com.myhourly.jewellery.order.entity.Order;
import com.myhourly.jewellery.order.entity.OrderItem;
import org.springframework.stereotype.Component;

@Component
public class OrderMapper {

    public OrderResponse toResponse(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getCustomerId(),
                order.getOrderStatus(),
                order.getPaymentStatus(),
                order.getSubtotalAmount(),
                order.getDiscountAmount(),
                order.getTaxRatePercent(),
                order.getTaxAmount(),
                order.getTotalAmount(),
                order.getItems().stream().map(this::toResponse).toList(),
                order.getCreatedBy(),
                order.getCreatedAt(),
                order.getUpdatedBy(),
                order.getUpdatedAt());
    }

    public OrderItemResponse toResponse(OrderItem item) {
        return new OrderItemResponse(
                item.getId(),
                item.getProductId(),
                item.getProductSku(),
                item.getProductName(),
                item.getQuantity(),
                item.getNetWeight(),
                item.getMetalRateId(),
                item.getRatePerGram(),
                item.getMetalValue(),
                item.getMakingCharge(),
                item.getLineTotal());
    }
}
