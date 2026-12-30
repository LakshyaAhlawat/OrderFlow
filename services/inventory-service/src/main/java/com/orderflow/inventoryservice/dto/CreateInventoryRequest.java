package com.orderflow.inventoryservice.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import com.orderflow.inventoryservice.validation.ValidProductId;

public record CreateInventoryRequest(
		@ValidProductId String productId,
		@NotNull @PositiveOrZero Integer quantity) {
}
