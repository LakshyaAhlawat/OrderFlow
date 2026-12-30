package com.orderflow.inventoryservice;

import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.orderflow.inventoryservice.dto.CreateInventoryRequest;
import com.orderflow.inventoryservice.dto.InventoryResponse;
import com.orderflow.inventoryservice.dto.RestockRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
@ActiveProfiles("test")
class InventoryApiIntegrationTest {

	private static final String INVENTORY = "/api/v1/inventory";
	private static final String PRODUCT = INVENTORY + "/P1";
	private static final String RESTOCK = PRODUCT + "/restock";

	@Autowired
	private TestRestTemplate client;

	@Autowired
	private JdbcTemplate jdbc;

	@BeforeEach
	void clearInventory() {
		jdbc.update("DELETE FROM inventory_reservations");
		jdbc.update("DELETE FROM inventory");
	}

	@ParameterizedTest
	@ValueSource(ints = {0, 10})
	void createsAndRetrievesInventory(int quantity) {
		var created = create("P1", quantity);
		assertThat(created.productId()).isEqualTo("P1");
		assertThat(created.availableQuantity()).isEqualTo(quantity);
		assertThat(created.reservedQuantity()).isZero();
		assertThat(created.createdAt()).isNotNull();
		assertThat(created.updatedAt()).isEqualTo(created.createdAt());

		var fetched = client.getForEntity(PRODUCT, InventoryResponse.class);
		assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(fetched.getBody()).isEqualTo(created);
	}

	@Test
	void duplicateLeavesExistingStockUntouched() {
		var original = create("P1", 10);
		var duplicate = client.postForEntity(INVENTORY, new CreateInventoryRequest("P1", 99), JsonNode.class);
		assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(duplicate.getBody().path("code").asText()).isEqualTo("INVENTORY_ALREADY_EXISTS");
		assertThat(duplicate.getBody().get("status").asInt()).isEqualTo(409);
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class)).isEqualTo(original);
	}

	@Test
	void concurrentCreatesKeepOnlyTheWinningRequest() throws Exception {
		var responses = postTogether(INVENTORY, new CreateInventoryRequest("P1", 3),
				new CreateInventoryRequest("P1", 7));
		assertThat(responses).extracting(ResponseEntity::getStatusCode)
				.containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
		int winner = responses.getFirst().getStatusCode() == HttpStatus.CREATED ? 0 : 1;
		var stored = client.getForObject(PRODUCT, JsonNode.class);
		assertThat(stored).isEqualTo(responses.get(winner).getBody());
		assertThat(stored.get("availableQuantity").asInt()).isEqualTo(winner == 0 ? 3 : 7);
	}

	@Test
	void listsByAscendingProductId() {
		assertThat(client.getForObject(INVENTORY, InventoryResponse[].class)).isEmpty();
		create("B", 1);
		create("A", 2);
		var response = client.getForEntity(INVENTORY, InventoryResponse[].class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody()).extracting(InventoryResponse::productId).containsExactly("A", "B");
	}

	@Test
	void missingProductReturnsNotFoundForLookupAndRestock() {
		var lookup = client.getForEntity(PRODUCT, JsonNode.class);
		assertThat(lookup.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(lookup.getBody().get("path").asText()).isEqualTo(PRODUCT);
		var restock = client.postForEntity(RESTOCK, new RestockRequest(1), JsonNode.class);
		assertThat(restock.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
	}

	@Test
	void restockReturnsUpdatedInventory() {
		var original = create("P1", 10);
		var response = client.postForEntity(RESTOCK, new RestockRequest(5), InventoryResponse.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		var updated = response.getBody();
		assertThat(updated.availableQuantity()).isEqualTo(15);
		assertThat(updated.reservedQuantity()).isZero();
		assertThat(updated.createdAt()).isEqualTo(original.createdAt());
		assertThat(updated.updatedAt()).isAfter(original.updatedAt());
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class)).isEqualTo(updated);
	}

	@Test
	void concurrentRestocksApplyBothIncrements() throws Exception {
		create("P1", 10);
		var responses = postTogether(RESTOCK, new RestockRequest(5), new RestockRequest(5));
		assertThat(responses).allSatisfy(response -> assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK));
		assertThat(responses).extracting(response -> response.getBody().get("availableQuantity").asInt())
				.containsExactlyInAnyOrder(15, 20);
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class).availableQuantity()).isEqualTo(20);
	}

	@Test
	void acceptsMaximumAndRejectsOverflowWithoutChangingStock() {
		create("P1", Integer.MAX_VALUE - 1);
		var maximum = client.postForObject(RESTOCK, new RestockRequest(1), InventoryResponse.class);
		assertThat(maximum.availableQuantity()).isEqualTo(Integer.MAX_VALUE);
		var overflow = client.postForEntity(RESTOCK, new RestockRequest(1), JsonNode.class);
		assertThat(overflow.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(overflow.getBody().path("code").asText()).isEqualTo("STOCK_LIMIT_EXCEEDED");
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class)).isEqualTo(maximum);
	}

	@Test
	void restockCountsReservedStockTowardLimit() {
		create("P1", Integer.MAX_VALUE - 6);
		jdbc.update("UPDATE inventory SET reserved_quantity = 5 WHERE product_id = 'P1'");
		var maximum = client.postForObject(RESTOCK, new RestockRequest(1), InventoryResponse.class);
		assertThat(maximum.availableQuantity()).isEqualTo(Integer.MAX_VALUE - 5);
		assertThat(maximum.reservedQuantity()).isEqualTo(5);

		var overflow = client.postForEntity(RESTOCK, new RestockRequest(1), JsonNode.class);
		assertThat(overflow.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(overflow.getBody().path("code").asText()).isEqualTo("STOCK_LIMIT_EXCEEDED");
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class)).isEqualTo(maximum);
	}

	@Test
	void acceptsMaximumLengthProductIdAcrossEndpoints() {
		String id = "Az_9-" + "a".repeat(95);
		var original = create(id, 1);
		String path = INVENTORY + "/" + id;
		assertThat(client.getForObject(path, InventoryResponse.class)).isEqualTo(original);
		var updated = client.postForObject(path + "/restock", new RestockRequest(1), InventoryResponse.class);
		assertThat(updated.availableQuantity()).isEqualTo(2);
	}

	@Test
	void rejectsInvalidProductIdsInBody() {
		for (String id : List.of("", "  ", "a".repeat(101), "A/B", "A B", "..", "A?B", "A#B", "A%2FB")) {
			var response = client.postForEntity(INVENTORY, new CreateInventoryRequest(id, 1), JsonNode.class);
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
			assertThat(response.getBody().get("errors").has("productId")).isTrue();
		}
	}

	@Test
	void rejectsInvalidProductIdsInPath() {
		String path = INVENTORY + "/A!B";
		var lookup = client.getForEntity(path, JsonNode.class);
		assertThat(lookup.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(lookup.getBody().get("message").asText()).contains("Product ID");
		assertThat(client.getForEntity(INVENTORY + "/" + "a".repeat(101), JsonNode.class).getStatusCode())
				.isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(client.postForEntity(path + "/restock", new RestockRequest(1), JsonNode.class).getStatusCode())
				.isEqualTo(HttpStatus.BAD_REQUEST);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{}", "{\"quantity\":1}", "{\"productId\":\"P1\"}",
			"{\"productId\":\"P1\",\"quantity\":-1}", "{\"productId\":\"P1\",\"quantity\":1.5}",
			"{\"productId\":\"P1\",\"quantity\":1,\"reservedQuantity\":5}", "{"})
	void rejectsInvalidCreation(String json) {
		assertBadRequest(INVENTORY, json);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory", Long.class)).isZero();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(ints = {0, -1})
	void rejectsInvalidRestockQuantity(Integer quantity) {
		var original = create("P1", 10);
		var response = client.postForEntity(RESTOCK, new RestockRequest(quantity), JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class)).isEqualTo(original);
	}

	@ParameterizedTest
	@ValueSource(strings = {"{}", "{\"quantity\":1.5}", "{\"quantity\":1,\"extra\":2}", "{"})
	void rejectsInvalidRestockJson(String json) {
		var original = create("P1", 10);
		assertBadRequest(RESTOCK, json);
		assertThat(client.getForObject(PRODUCT, InventoryResponse.class)).isEqualTo(original);
	}

	@Test
	void migrationRejectsBlankIdsAndNegativeStock() {
		String sql = """
				INSERT INTO inventory (product_id, available_quantity, reserved_quantity, created_at, updated_at)
				VALUES (?, ?, ?, now(), now())
				""";
		assertThatThrownBy(() -> jdbc.update(sql, " \t", 0, 0)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(sql, "P1", -1, 0)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(sql, "P2", 0, -1)).isInstanceOf(DataIntegrityViolationException.class);
	}

	private InventoryResponse create(String productId, int quantity) {
		var request = new CreateInventoryRequest(productId, quantity);
		var response = client.postForEntity(INVENTORY, request, InventoryResponse.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		assertThat(response.getHeaders().getLocation().getPath()).isEqualTo(INVENTORY + "/" + productId);
		return response.getBody();
	}

	private void assertBadRequest(String path, String json) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.APPLICATION_JSON);
		var response = client.postForEntity(path, new HttpEntity<>(json, headers), JsonNode.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(response.getBody().get("status").asInt()).isEqualTo(400);
		assertThat(response.getBody().hasNonNull("message")).isTrue();
	}

	private List<ResponseEntity<JsonNode>> postTogether(String path, Object first, Object second) throws Exception {
		var start = new CyclicBarrier(2);
		try (var executor = Executors.newFixedThreadPool(2)) {
			var requests = List.of(first, second).stream().map(body -> executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return client.postForEntity(path, body, JsonNode.class);
			})).toList();
			return List.of(requests.getFirst().get(30, TimeUnit.SECONDS), requests.getLast().get(30, TimeUnit.SECONDS));
		}
	}
}
