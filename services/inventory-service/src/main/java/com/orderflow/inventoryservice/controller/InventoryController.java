package com.orderflow.inventoryservice.controller;

import java.net.URI;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import com.orderflow.inventoryservice.dto.CreateInventoryRequest;
import com.orderflow.inventoryservice.dto.InventoryResponse;
import com.orderflow.inventoryservice.dto.RestockRequest;
import com.orderflow.inventoryservice.service.InventoryService;

@RestController
@RequestMapping("/api/v1/inventory")
public class InventoryController {

	private final InventoryService service;

	public InventoryController(InventoryService service) {
		this.service = service;
	}

	@PostMapping
	public ResponseEntity<InventoryResponse> createInventory(@Valid @RequestBody CreateInventoryRequest request) {
		InventoryResponse inventory = service.createInventory(request);
		URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
				.pathSegment("{productId}").encode().buildAndExpand(inventory.productId()).toUri();
		return ResponseEntity.created(location).body(inventory);
	}

	@GetMapping("/{productId}")
	public InventoryResponse getInventory(@PathVariable @NotBlank @Size(max = 100) String productId) {
		return service.getInventory(productId);
	}

	@GetMapping
	public List<InventoryResponse> getAllInventory() {
		return service.getAllInventory();
	}

	@PostMapping("/{productId}/restock")
	public InventoryResponse restock(@PathVariable @NotBlank @Size(max = 100) String productId,
			@Valid @RequestBody RestockRequest request) {
		return service.restock(productId, request);
	}
}
