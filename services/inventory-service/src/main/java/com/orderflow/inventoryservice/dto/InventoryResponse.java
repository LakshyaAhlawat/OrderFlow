package com.orderflow.inventoryservice.dto;

import java.time.Instant;

import com.orderflow.inventoryservice.entity.Inventory;

public record InventoryResponse(String productId, Integer availableQuantity, Integer reservedQuantity,
		Instant createdAt, Instant updatedAt) {

	public static InventoryResponse from(Inventory inventory) {
		return new InventoryResponse(inventory.getProductId(), inventory.getAvailableQuantity(),
				inventory.getReservedQuantity(), inventory.getCreatedAt(), inventory.getUpdatedAt());
	}
}
