package com.orderflow.inventoryservice.exception;

public class InventoryNotFoundException extends RuntimeException {

	public InventoryNotFoundException(String productId) {
		super("Inventory for product " + productId + " was not found");
	}
}
