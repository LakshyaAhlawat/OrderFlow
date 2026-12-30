package com.orderflow.inventoryservice.service;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orderflow.inventoryservice.dto.CreateInventoryRequest;
import com.orderflow.inventoryservice.dto.InventoryResponse;
import com.orderflow.inventoryservice.dto.RestockRequest;
import com.orderflow.inventoryservice.exception.InventoryConflictException;
import com.orderflow.inventoryservice.exception.InventoryNotFoundException;
import com.orderflow.inventoryservice.repository.InventoryRepository;

import static com.orderflow.inventoryservice.exception.InventoryConflictException.Code.INVENTORY_ALREADY_EXISTS;
import static com.orderflow.inventoryservice.exception.InventoryConflictException.Code.STOCK_LIMIT_EXCEEDED;

@Service
@Transactional(readOnly = true)
public class InventoryService {

	private final InventoryRepository repository;

	public InventoryService(InventoryRepository repository) {
		this.repository = repository;
	}

	@Transactional
	public InventoryResponse createInventory(CreateInventoryRequest request) {
		if (repository.insertIfAbsent(request.productId(), request.quantity()) == 0) {
			throw new InventoryConflictException(INVENTORY_ALREADY_EXISTS,
					"Inventory already exists for product " + request.productId());
		}
		return getInventory(request.productId());
	}

	public InventoryResponse getInventory(String productId) {
		return repository.findById(productId)
				.map(InventoryResponse::from)
				.orElseThrow(() -> new InventoryNotFoundException(productId));
	}

	public List<InventoryResponse> getAllInventory() {
		return repository.findAll(Sort.by("productId")).stream().map(InventoryResponse::from).toList();
	}

	@Transactional
	public InventoryResponse restock(String productId, RestockRequest request) {
		int updated = repository.restock(productId, request.quantity());
		InventoryResponse inventory = getInventory(productId);
		if (updated == 0) {
			throw new InventoryConflictException(STOCK_LIMIT_EXCEEDED,
					"Restock would exceed the combined available and reserved quantity limit");
		}
		return inventory;
	}
}
