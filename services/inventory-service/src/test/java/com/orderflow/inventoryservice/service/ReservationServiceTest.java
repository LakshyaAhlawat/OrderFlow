package com.orderflow.inventoryservice.service;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.orderflow.inventoryservice.dto.CreateReservationRequest;
import com.orderflow.inventoryservice.entity.InventoryReservation;
import com.orderflow.inventoryservice.entity.ReservationStatus;
import com.orderflow.inventoryservice.exception.InventoryConflictException;
import com.orderflow.inventoryservice.exception.InventoryConsistencyException;
import com.orderflow.inventoryservice.exception.InventoryNotFoundException;
import com.orderflow.inventoryservice.exception.ReservationNotFoundException;
import com.orderflow.inventoryservice.repository.InventoryRepository;
import com.orderflow.inventoryservice.repository.ReservationRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReservationServiceTest {

	private final ReservationRepository reservations = mock(ReservationRepository.class);
	private final InventoryRepository inventory = mock(InventoryRepository.class);
	private final ReservationService service = new ReservationService(reservations, inventory);
	private final CreateReservationRequest request = new CreateReservationRequest(101L, "P1", 3);

	@Test
	void claimsAndReservesNewOrder() {
		when(reservations.claim(101L, "P1", 3)).thenReturn(1);
		when(inventory.reserve("P1", 3)).thenReturn(1);
		givenReservation(ReservationStatus.RESERVED);

		var result = service.reserve(request);
		assertThat(result.created()).isTrue();
		assertThat(result.reservation().status()).isEqualTo(ReservationStatus.RESERVED);
	}

	@Test
	void failedStockUpdateThrowsConflict() {
		when(reservations.claim(101L, "P1", 3)).thenReturn(1);
		assertThatThrownBy(() -> service.reserve(request))
				.isInstanceOf(InventoryConflictException.class).hasMessageContaining("Insufficient");
	}

	@Test
	void noClaimOrExistingOrderMeansMissingProduct() {
		assertThatThrownBy(() -> service.reserve(request)).isInstanceOf(InventoryNotFoundException.class);
		verifyNoInteractions(inventory);
	}

	@Test
	void releasedOrderCannotBeReused() {
		givenReservation(ReservationStatus.RELEASED);
		var result = service.reserve(request);
		assertThat(result.created()).isFalse();
		assertThat(result.reservation().status()).isEqualTo(ReservationStatus.RELEASED);
		assertThatThrownBy(() -> service.reserve(new CreateReservationRequest(101L, "P2", 3)))
				.isInstanceOf(InventoryConflictException.class);
		verifyNoInteractions(inventory);
	}

	@Test
	void restoresStoredQuantityOnlyAfterTransition() {
		givenReservation(ReservationStatus.RELEASED);
		when(reservations.markReleased(101L)).thenReturn(1);
		when(inventory.restore("P1", 3)).thenReturn(1);
		assertThat(service.release(101L).status()).isEqualTo(ReservationStatus.RELEASED);
	}

	@Test
	void duplicateReleaseSkipsRestoration() {
		givenReservation(ReservationStatus.RELEASED);
		assertThat(service.release(101L).status()).isEqualTo(ReservationStatus.RELEASED);
		verifyNoInteractions(inventory);
	}

	@Test
	void failedRestorationThrowsConsistencyError() {
		givenReservation(ReservationStatus.RELEASED);
		when(reservations.markReleased(101L)).thenReturn(1);
		assertThatThrownBy(() -> service.release(101L)).isInstanceOf(InventoryConsistencyException.class);
	}

	@Test
	void releaseCannotReportSuccessForOrderCreatedAfterUpdate() {
		givenReservation(ReservationStatus.RESERVED);
		assertThatThrownBy(() -> service.release(101L)).isInstanceOf(ReservationNotFoundException.class);
		verifyNoInteractions(inventory);
	}

	private void givenReservation(ReservationStatus status) {
		var reservation = mock(InventoryReservation.class);
		when(reservation.getOrderId()).thenReturn(101L);
		when(reservation.getProductId()).thenReturn("P1");
		when(reservation.getQuantity()).thenReturn(3);
		when(reservation.getStatus()).thenReturn(status);
		when(reservations.findById(101L)).thenReturn(Optional.of(reservation));
	}
}
