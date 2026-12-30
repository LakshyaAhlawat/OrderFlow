package com.orderflow.orderservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateOrderRequest(
		@NotBlank @Size(max = 100) String customerId,
		@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,100}",
				message = "Product ID must contain 1 to 100 ASCII letters, digits, hyphens or underscores")
		String productId,
		@NotNull @Positive Integer quantity) {
}
