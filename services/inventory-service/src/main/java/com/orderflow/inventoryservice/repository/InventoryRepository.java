package com.orderflow.inventoryservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.orderflow.inventoryservice.entity.Inventory;

public interface InventoryRepository extends JpaRepository<Inventory, String> {

	@Modifying
	@Query(value = """
			INSERT INTO inventory (product_id, available_quantity, created_at, updated_at)
			VALUES (:productId, :quantity, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
			ON CONFLICT (product_id) DO NOTHING
			""", nativeQuery = true)
	int insertIfAbsent(String productId, int quantity);

	@Modifying(clearAutomatically = true)
	@Query(value = """
			UPDATE inventory
			SET available_quantity = available_quantity + :quantity, updated_at = clock_timestamp()
			WHERE product_id = :productId
			  AND CAST(available_quantity AS bigint) + CAST(reserved_quantity AS bigint) + :quantity <= 2147483647
			""", nativeQuery = true)
	int restock(String productId, int quantity);

	@Modifying(clearAutomatically = true)
	@Query(value = """
			UPDATE inventory
			SET available_quantity = available_quantity - :quantity,
			    reserved_quantity = reserved_quantity + :quantity,
			    updated_at = clock_timestamp()
			WHERE product_id = :productId AND available_quantity >= :quantity
			""", nativeQuery = true)
	int reserve(String productId, int quantity);

	@Modifying(clearAutomatically = true)
	@Query(value = """
			UPDATE inventory
			SET available_quantity = available_quantity + :quantity,
			    reserved_quantity = reserved_quantity - :quantity,
			    updated_at = clock_timestamp()
			WHERE product_id = :productId AND reserved_quantity >= :quantity
			""", nativeQuery = true)
	int restore(String productId, int quantity);
}
