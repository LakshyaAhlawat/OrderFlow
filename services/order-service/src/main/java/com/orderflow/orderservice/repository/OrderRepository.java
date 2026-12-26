package com.orderflow.orderservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.orderflow.orderservice.entity.Order;

public interface OrderRepository extends JpaRepository<Order, Long> {
}
