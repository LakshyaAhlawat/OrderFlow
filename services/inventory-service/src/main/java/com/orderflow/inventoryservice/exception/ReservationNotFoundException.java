package com.orderflow.inventoryservice.exception;

public class ReservationNotFoundException extends RuntimeException {

	public ReservationNotFoundException(Long orderId) {
		super("Reservation for order " + orderId + " was not found");
	}
}
