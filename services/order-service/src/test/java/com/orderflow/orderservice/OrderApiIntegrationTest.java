package com.orderflow.orderservice;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import com.orderflow.orderservice.dto.CreateOrderRequest;
import com.orderflow.orderservice.dto.OrderResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
class OrderApiIntegrationTest {

	private static final String ORDERS = "/api/v1/orders";

	@Autowired
	private TestRestTemplate client;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void clearOrders() {
		jdbc.update("DELETE FROM orders");
	}

	@Test
	void createsPersistsAndRetrievesPendingOrder() {
		var request = new CreateOrderRequest("CUST-101", "PROD-101", 2);
		var response = client.postForEntity(ORDERS, request, JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		JsonNode order = response.getBody();
		long id = order.get("id").asLong();
		assertThat(id).isPositive();
		assertThat(order.get("status").asText()).isEqualTo("PENDING");
		assertThat(order.get("customerId").asText()).isEqualTo(request.customerId());
		assertThat(order.get("productId").asText()).isEqualTo(request.productId());
		assertThat(order.get("quantity").asInt()).isEqualTo(2);
		Instant created = Instant.parse(order.get("createdAt").asText());
		assertThat(Instant.parse(order.get("updatedAt").asText())).isAfterOrEqualTo(created);
		assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, id))
				.isEqualTo("PENDING");

		var location = response.getHeaders().getLocation();
		assertThat(location.getPath()).isEqualTo(ORDERS + "/" + id);
		var fetched = client.getForEntity(location, JsonNode.class);
		assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(fetched.getBody()).isEqualTo(order);
	}

	@Test
	void migrationEnforcesPositiveQuantity() {
		assertThat(jdbc.queryForObject(
				"SELECT success FROM flyway_schema_history WHERE version = '1'", Boolean.class)).isTrue();
		assertThatThrownBy(() -> jdbc.update("""
				INSERT INTO orders (customer_id, product_id, quantity, status, created_at, updated_at)
				VALUES ('C1', 'P1', 0, 'PENDING', now(), now())
				""")).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void emptyCollectionReturnsEmptyArray() {
		var response = client.getForEntity(ORDERS, OrderResponse[].class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody()).isEmpty();
	}

	@Test
	void listsNewestFirstAndBreaksTiesByDescendingId() {
		for (String product : new String[]{"A", "B", "C"}) {
			client.postForEntity(ORDERS, new CreateOrderRequest("C1", product, 1), OrderResponse.class);
		}
		jdbc.update("UPDATE orders SET created_at = '2026-01-01T00:00:00Z'");
		jdbc.update("UPDATE orders SET created_at = '2026-01-02T00:00:00Z' WHERE product_id = 'A'");
		var orders = client.getForObject(ORDERS, OrderResponse[].class);
		assertThat(orders).extracting(OrderResponse::productId).containsExactly("A", "C", "B");
	}

	@Test
	void missingOrderReturnsNotFound() {
		var response = client.getForEntity(ORDERS + "/999", JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(response.getBody().get("status").asInt()).isEqualTo(404);
		assertThat(response.getBody().get("path").asText()).isEqualTo(ORDERS + "/999");
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "0", "-1", "9223372036854775808"})
	void invalidIdReturnsBadRequest(String id) {
		var response = client.getForEntity(ORDERS + "/" + id, JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(response.getBody().get("status").asInt()).isEqualTo(400);
	}

	@Test
	void reportsBlankFieldsAndZeroQuantityTogether() {
		assertInvalidFields(new CreateOrderRequest(" ", "", 0));
	}

	@Test
	void reportsLongFieldsAndMissingQuantity() {
		assertInvalidFields(new CreateOrderRequest("a".repeat(101), "b".repeat(101), null));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"P/1", "P 1", "P.1", "P\u00e9"})
	void rejectsProductIdsUnsupportedByInventory(String productId) {
		var request = new CreateOrderRequest("C1", productId, 1);
		var response = client.postForEntity(ORDERS, request, JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(response.getBody().path("errors").has("productId")).isTrue();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
	}

	@Test
	void acceptsMaximumLengthInventoryProductId() {
		String productId = "Az_9-".repeat(20);
		var request = new CreateOrderRequest("C1", productId, 1);
		var response = client.postForEntity(ORDERS, request, OrderResponse.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(response.getBody().productId()).isEqualTo(productId);
	}

	private void assertInvalidFields(CreateOrderRequest request) {
		var response = client.postForEntity(ORDERS, request, JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		var body = response.getBody();
		assertThat(body.hasNonNull("timestamp")).isTrue();
		assertThat(body.hasNonNull("message")).isTrue();
		assertThat(body.get("path").asText()).isEqualTo(ORDERS);
		assertThat(body.get("errors").has("customerId")).isTrue();
		assertThat(body.get("errors").has("productId")).isTrue();
		assertThat(body.get("errors").has("quantity")).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {"{", "id", "status", "createdAt", "updatedAt"})
	void rejectsMalformedJsonAndServerManagedFields(String field) {
		String json = field.equals("{") ? field : """
				{"customerId":"C1","productId":"P1","quantity":1,"%s":"1"}
				""".formatted(field);
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		var response = client.postForEntity(ORDERS, new HttpEntity<>(json, headers), JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(response.getBody().get("message").asText()).contains("JSON");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Long.class)).isZero();
	}
}
