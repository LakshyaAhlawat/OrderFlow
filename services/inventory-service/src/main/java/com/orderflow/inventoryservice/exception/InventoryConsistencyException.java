package com.orderflow.inventoryservice.exception;

public class InventoryConsistencyException extends RuntimeException {

	public InventoryConsistencyException() {
		super("Unable to release reservation because reserved stock is inconsistent");
	}
}
