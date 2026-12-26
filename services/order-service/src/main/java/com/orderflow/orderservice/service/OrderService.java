package com.orderflow.orderservice.service;

import java.util.List;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.orderflow.orderservice.dto.CreateOrderRequest;
import com.orderflow.orderservice.dto.OrderResponse;
import com.orderflow.orderservice.entity.Order;
import com.orderflow.orderservice.exception.OrderNotFoundException;
import com.orderflow.orderservice.repository.OrderRepository;

@Service
@Transactional(readOnly = true)
public class OrderService {

	private final OrderRepository repository;

	public OrderService(OrderRepository repository) {
		this.repository = repository;
	}

	@Transactional
	public OrderResponse createOrder(CreateOrderRequest request) {
		Order order = new Order(request.customerId(), request.productId(), request.quantity());
		return OrderResponse.from(repository.save(order));
	}

	public OrderResponse getOrderById(Long id) {
		return repository.findById(id)
				.map(OrderResponse::from)
				.orElseThrow(() -> new OrderNotFoundException(id));
	}

	public List<OrderResponse> getAllOrders() {
		Sort newestFirst = Sort.by(Sort.Direction.DESC, "createdAt", "id");
		return repository.findAll(newestFirst).stream().map(OrderResponse::from).toList();
	}
}
