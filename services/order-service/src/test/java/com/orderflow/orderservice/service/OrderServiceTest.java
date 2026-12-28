package com.orderflow.orderservice.service;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import com.orderflow.orderservice.dto.CreateOrderRequest;
import com.orderflow.orderservice.entity.Order;
import com.orderflow.orderservice.entity.OrderStatus;
import com.orderflow.orderservice.exception.OrderNotFoundException;
import com.orderflow.orderservice.repository.OrderRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceTest {

	private final OrderRepository repository = mock(OrderRepository.class);
	private final OrderService service = new OrderService(repository);

	@Test
	void savesPendingOrderWithRequestedFields() {
		when(repository.save(any(Order.class))).thenAnswer(call -> call.getArgument(0));

		var order = service.createOrder(new CreateOrderRequest("C1", "P1", 2));

		assertThat(order.customerId()).isEqualTo("C1");
		assertThat(order.productId()).isEqualTo("P1");
		assertThat(order.quantity()).isEqualTo(2);
		assertThat(order.status()).isEqualTo(OrderStatus.PENDING);
	}

	@Test
	void mapsExistingOrderToResponse() {
		when(repository.findById(7L)).thenReturn(Optional.of(new Order("C2", "P2", 3)));
		assertThat(service.getOrderById(7L).productId()).isEqualTo("P2");
	}

	@Test
	void reportsMissingOrder() {
		when(repository.findById(7L)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> service.getOrderById(7L))
				.isInstanceOf(OrderNotFoundException.class).hasMessageContaining("7");
	}

	@Test
	void asksDatabaseForNewestOrdersFirst() {
		service.getAllOrders();
		verify(repository).findAll(Sort.by(Sort.Direction.DESC, "createdAt", "id"));
	}
}
