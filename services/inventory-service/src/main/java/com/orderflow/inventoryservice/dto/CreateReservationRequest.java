package com.orderflow.inventoryservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import com.orderflow.inventoryservice.validation.ValidProductId;

public record CreateReservationRequest(
		@NotNull @Positive Long orderId,
		@ValidProductId String productId,
		@NotNull @Positive Integer quantity) {
}
