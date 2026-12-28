package com.orderflow.inventoryservice.exception;

public class InventoryConflictException extends RuntimeException {

	public InventoryConflictException(String message) {
		super(message);
	}
}
