package com.orderflow.inventoryservice.controller;

import java.net.URI;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.orderflow.inventoryservice.dto.CreateReservationRequest;
import com.orderflow.inventoryservice.dto.ReservationResponse;
import com.orderflow.inventoryservice.service.ReservationService;

@RestController
@RequestMapping("/api/v1/inventory/reservations")
public class ReservationController {

	private final ReservationService service;

	public ReservationController(ReservationService service) {
		this.service = service;
	}

	@PostMapping
	public ResponseEntity<ReservationResponse> reserve(@Valid @RequestBody CreateReservationRequest request) {
		var result = service.reserve(request);
		if (!result.created()) {
			return ResponseEntity.ok(result.reservation());
		}
		URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
				.path("/{orderId}").buildAndExpand(request.orderId()).toUri();
		return ResponseEntity.created(location).body(result.reservation());
	}

	@PostMapping("/{orderId}/release")
	public ReservationResponse release(@PathVariable @Positive Long orderId) {
		return service.release(orderId);
	}

	@GetMapping("/{orderId}")
	public ReservationResponse getReservation(@PathVariable @Positive Long orderId) {
		return service.getReservation(orderId);
	}
}
