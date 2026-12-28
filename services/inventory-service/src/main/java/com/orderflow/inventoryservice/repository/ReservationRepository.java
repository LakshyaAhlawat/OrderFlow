package com.orderflow.inventoryservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.orderflow.inventoryservice.entity.InventoryReservation;

public interface ReservationRepository extends JpaRepository<InventoryReservation, Long> {

	@Modifying(clearAutomatically = true)
	@Query(value = """
			INSERT INTO inventory_reservations (order_id, product_id, quantity, status, created_at, updated_at)
			SELECT :orderId, product_id, :quantity, 'RESERVED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
			FROM inventory WHERE product_id = :productId
			ON CONFLICT (order_id) DO NOTHING
			""", nativeQuery = true)
	int claim(Long orderId, String productId, int quantity);

	@Modifying(clearAutomatically = true)
	@Query(value = """
			UPDATE inventory_reservations
			SET status = 'RELEASED', updated_at = clock_timestamp()
			WHERE order_id = :orderId AND status = 'RESERVED'
			""", nativeQuery = true)
	int markReleased(Long orderId);
}
