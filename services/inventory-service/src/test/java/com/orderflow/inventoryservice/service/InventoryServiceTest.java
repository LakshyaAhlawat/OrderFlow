package com.orderflow.inventoryservice.service;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import com.orderflow.inventoryservice.dto.CreateInventoryRequest;
import com.orderflow.inventoryservice.dto.RestockRequest;
import com.orderflow.inventoryservice.entity.Inventory;
import com.orderflow.inventoryservice.exception.InventoryConflictException;
import com.orderflow.inventoryservice.exception.InventoryNotFoundException;
import com.orderflow.inventoryservice.repository.InventoryRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InventoryServiceTest {

	private final InventoryRepository repository = mock(InventoryRepository.class);
	private final InventoryService service = new InventoryService(repository);

	@Test
	void returnsInsertedStock() {
		when(repository.insertIfAbsent("P1", 10)).thenReturn(1);
		givenStock(10);

		var response = service.createInventory(new CreateInventoryRequest("P1", 10));

		assertThat(response.productId()).isEqualTo("P1");
		assertThat(response.availableQuantity()).isEqualTo(10);
		assertThat(response.reservedQuantity()).isZero();
	}

	@Test
	void rejectsDuplicateInsert() {
		when(repository.insertIfAbsent("P1", 5)).thenReturn(0);
		assertThatThrownBy(() -> service.createInventory(new CreateInventoryRequest("P1", 5)))
				.isInstanceOf(InventoryConflictException.class);
	}

	@Test
	void listsByProductId() {
		service.getAllInventory();
		verify(repository).findAll(Sort.by("productId"));
	}

	@Test
	void returnsRefreshedStock() {
		when(repository.restock("P1", 5)).thenReturn(1);
		givenStock(15);
		assertThat(service.restock("P1", new RestockRequest(5)).availableQuantity()).isEqualTo(15);
	}

	@Test
	void reportsMissingProductOnRestock() {
		when(repository.findById("P1")).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.restock("P1", new RestockRequest(1)))
				.isInstanceOf(InventoryNotFoundException.class);
	}

	@Test
	void reportsOverflowForExistingProduct() {
		when(repository.restock("P1", 1)).thenReturn(0);
		givenStock(Integer.MAX_VALUE);
		assertThatThrownBy(() -> service.restock("P1", new RestockRequest(1)))
				.isInstanceOf(InventoryConflictException.class);
	}

	private void givenStock(int quantity) {
		Inventory inventory = mock(Inventory.class);
		when(inventory.getProductId()).thenReturn("P1");
		when(inventory.getAvailableQuantity()).thenReturn(quantity);
		when(inventory.getReservedQuantity()).thenReturn(0);
		when(repository.findById("P1")).thenReturn(Optional.of(inventory));
	}
}
