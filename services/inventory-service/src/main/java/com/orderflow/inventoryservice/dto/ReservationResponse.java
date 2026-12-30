package com.orderflow.inventoryservice.dto;

import java.time.Instant;

import com.orderflow.inventoryservice.entity.InventoryReservation;
import com.orderflow.inventoryservice.entity.ReservationStatus;

public record ReservationResponse(Long orderId, String productId, Integer quantity,
		ReservationStatus status, Instant createdAt, Instant updatedAt) {

	public static ReservationResponse from(InventoryReservation reservation) {
		return new ReservationResponse(reservation.getOrderId(), reservation.getProductId(),
				reservation.getQuantity(), reservation.getStatus(), reservation.getCreatedAt(), reservation.getUpdatedAt());
	}
}
