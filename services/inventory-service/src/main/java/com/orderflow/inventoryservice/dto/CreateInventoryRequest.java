package com.orderflow.inventoryservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record CreateInventoryRequest(
		@NotBlank @Size(max = 100) String productId,
		@NotNull @PositiveOrZero Integer quantity) {
}
