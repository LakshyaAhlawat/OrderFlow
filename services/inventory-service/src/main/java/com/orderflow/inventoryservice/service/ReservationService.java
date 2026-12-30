package com.orderflow.inventoryservice.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.orderflow.inventoryservice.dto.CreateReservationRequest;
import com.orderflow.inventoryservice.dto.ReservationResponse;
import com.orderflow.inventoryservice.entity.ReservationStatus;
import com.orderflow.inventoryservice.exception.InventoryConflictException;
import com.orderflow.inventoryservice.exception.InventoryConsistencyException;
import com.orderflow.inventoryservice.exception.InventoryNotFoundException;
import com.orderflow.inventoryservice.exception.ReservationNotFoundException;
import com.orderflow.inventoryservice.repository.InventoryRepository;
import com.orderflow.inventoryservice.repository.ReservationRepository;

import static com.orderflow.inventoryservice.exception.InventoryConflictException.Code.INSUFFICIENT_STOCK;
import static com.orderflow.inventoryservice.exception.InventoryConflictException.Code.RESERVATION_MISMATCH;

@Service
@Transactional(readOnly = true)
public class ReservationService {

	public record ReservationResult(ReservationResponse reservation, boolean created) {
	}

	private final ReservationRepository reservations;
	private final InventoryRepository inventory;

	public ReservationService(ReservationRepository reservations, InventoryRepository inventory) {
		this.reservations = reservations;
		this.inventory = inventory;
	}

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public ReservationResult reserve(CreateReservationRequest request) {
		int inserted = reservations.claim(request.orderId(), request.productId(), request.quantity());
		if (inserted == 0) {
			// A fresh statement sees the winning insert after ON CONFLICT waited for it.
			var existing = reservations.findById(request.orderId())
					.orElseThrow(() -> new InventoryNotFoundException(request.productId()));
			if (!existing.getProductId().equals(request.productId()) || !existing.getQuantity().equals(request.quantity())) {
				throw new InventoryConflictException(RESERVATION_MISMATCH,
					"Order already has a reservation with a different product or quantity");
			}
			return new ReservationResult(ReservationResponse.from(existing), false);
		}

		if (inventory.reserve(request.productId(), request.quantity()) != 1) {
			throw new InventoryConflictException(INSUFFICIENT_STOCK,
					"Insufficient stock for product " + request.productId());
		}
		return new ReservationResult(getReservation(request.orderId()), true);
	}

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public ReservationResponse release(Long orderId) {
		int transitioned = reservations.markReleased(orderId);
		var reservation = getReservation(orderId);
		if (transitioned == 0) {
			// A RESERVED row first visible after the update was created concurrently.
			if (reservation.status() != ReservationStatus.RELEASED) {
				throw new ReservationNotFoundException(orderId);
			}
			return reservation;
		}

		if (inventory.restore(reservation.productId(), reservation.quantity()) != 1) {
			throw new InventoryConsistencyException();
		}
		return reservation;
	}

	public ReservationResponse getReservation(Long orderId) {
		return reservations.findById(orderId)
				.map(ReservationResponse::from)
				.orElseThrow(() -> new ReservationNotFoundException(orderId));
	}
}
