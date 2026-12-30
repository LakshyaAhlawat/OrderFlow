package com.orderflow.inventoryservice.exception;

public class InventoryConflictException extends RuntimeException {

	public enum Code {
		INVENTORY_ALREADY_EXISTS,
		STOCK_LIMIT_EXCEEDED,
		RESERVATION_MISMATCH,
		INSUFFICIENT_STOCK
	}

	private final Code code;

	public InventoryConflictException(Code code, String message) {
		super(message);
		this.code = code;
	}

	public Code getCode() {
		return code;
	}
}
