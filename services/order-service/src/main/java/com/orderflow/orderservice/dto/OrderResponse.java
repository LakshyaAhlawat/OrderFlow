package com.orderflow.orderservice.dto;

import java.time.Instant;

import com.orderflow.orderservice.entity.Order;
import com.orderflow.orderservice.entity.OrderStatus;

public record OrderResponse(Long id, String customerId, String productId, Integer quantity,
		OrderStatus status, Instant createdAt, Instant updatedAt) {

	public static OrderResponse from(Order order) {
		return new OrderResponse(order.getId(), order.getCustomerId(), order.getProductId(),
				order.getQuantity(), order.getStatus(), order.getCreatedAt(), order.getUpdatedAt());
	}
}
