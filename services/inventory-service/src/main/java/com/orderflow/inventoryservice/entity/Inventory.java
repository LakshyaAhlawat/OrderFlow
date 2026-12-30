package com.orderflow.inventoryservice.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "inventory")
public class Inventory {

	@Id
	@Column(name = "product_id", length = 100)
	private String productId;

	@Column(name = "available_quantity", nullable = false)
	private Integer availableQuantity;

	@Column(name = "reserved_quantity", nullable = false)
	private Integer reservedQuantity;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Inventory() {
	}

	public String getProductId() {
		return productId;
	}

	public Integer getAvailableQuantity() {
		return availableQuantity;
	}

	public Integer getReservedQuantity() {
		return reservedQuantity;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
