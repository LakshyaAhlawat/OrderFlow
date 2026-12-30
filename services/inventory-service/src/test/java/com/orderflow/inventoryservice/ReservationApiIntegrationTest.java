package com.orderflow.inventoryservice;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.orderflow.inventoryservice.dto.CreateInventoryRequest;
import com.orderflow.inventoryservice.dto.CreateReservationRequest;
import com.orderflow.inventoryservice.dto.RestockRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
@ActiveProfiles("test")
class ReservationApiIntegrationTest {

	private static final String INVENTORY = "/api/v1/inventory";
	private static final String RESERVATIONS = INVENTORY + "/reservations";
	private static final String ORDER = RESERVATIONS + "/101";
	private static final String RELEASE = ORDER + "/release";
	private static final String RESTOCK = INVENTORY + "/P1/restock";
	private static final CreateReservationRequest REQUEST = new CreateReservationRequest(101L, "P1", 3);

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
	@ValueSource(ints = {3, 10})
	void reservesAndRetrievesIncludingExactStock(int stock) {
		create("P1", stock);
		var response = post(RESERVATIONS, REQUEST);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		var location = response.getHeaders().getLocation();
		assertThat(location.getPath()).isEqualTo(ORDER);
		var body = response.getBody();
		assertThat(body.get("orderId").asLong()).isEqualTo(101L);
		assertThat(body.get("productId").asText()).isEqualTo("P1");
		assertThat(body.get("quantity").asInt()).isEqualTo(3);
		assertThat(body.get("status").asText()).isEqualTo("RESERVED");
		assertThat(Instant.parse(body.get("createdAt").asText())).isEqualTo(Instant.parse(body.get("updatedAt").asText()));
		var fetched = client.getForEntity(location, JsonNode.class);
		assertThat(fetched.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(fetched.getBody()).isEqualTo(body);
		assertStock("P1", stock - 3, 3);
		assertStored(body);
	}

	@Test
	void insufficientStockRollsBackClaimAndAllowsRetry() {
		create("P1", 2);
		var failure = post(RESERVATIONS, REQUEST);
		assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertThat(failure.getBody().path("code").asText()).isEqualTo("INSUFFICIENT_STOCK");
		assertCount(0);
		assertStock("P1", 2, 0);
		assertThat(post(RESTOCK, new RestockRequest(1)).getStatusCode()).isEqualTo(HttpStatus.OK);
		reserve();
		assertStock("P1", 0, 3);
		assertCount(1);
	}

	@Test
	void missingProductOrReservationReturnsNotFound() {
		assertThat(post(RESERVATIONS, REQUEST).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(client.getForEntity(ORDER, JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(post(RELEASE, null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertCount(0);
	}

	@Test
	void identicalRetryPreservesTimestampsAndConflictsNeverMoveStock() {
		create("P1", 3);
		create("P2", 10);
		var original = reserve();
		var retry = post(RESERVATIONS, REQUEST);
		assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(retry.getBody()).isEqualTo(original);
		for (var different : List.of(new CreateReservationRequest(101L, "P1", 1),
				new CreateReservationRequest(101L, "P2", 3), new CreateReservationRequest(101L, "MISSING", 3))) {
			var conflict = post(RESERVATIONS, different);
			assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
			assertThat(conflict.getBody().path("code").asText()).isEqualTo("RESERVATION_MISMATCH");
		}
		assertStock("P1", 0, 3);
		assertStock("P2", 10, 0);
		assertStored(original);
	}

	@Test
	void releaseUsesStoredQuantityAndIsFinal() {
		create("P1", 10);
		var original = reserve();
		var response = post(RELEASE, Map.of("quantity", 1));
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		var released = response.getBody();
		assertThat(released.get("status").asText()).isEqualTo("RELEASED");
		assertThat(released.get("createdAt")).isEqualTo(original.get("createdAt"));
		assertThat(Instant.parse(released.get("updatedAt").asText()))
				.isAfter(Instant.parse(original.get("updatedAt").asText()));
		assertStock("P1", 10, 0);
		for (var retry : List.of(post(RELEASE, null), post(RESERVATIONS, REQUEST))) {
			assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(retry.getBody()).isEqualTo(released);
		}
		assertThat(post(RESERVATIONS, new CreateReservationRequest(101L, "P1", 4)).getStatusCode())
				.isEqualTo(HttpStatus.CONFLICT);
		assertStock("P1", 10, 0);
		assertStored(released);
	}

	@Test
	void failedRestorationRollsBackStatusAndTimestamp() {
		create("P1", 4);
		var original = reserve();
		jdbc.update("UPDATE inventory SET reserved_quantity = 2 WHERE product_id = 'P1'");
		var response = post(RELEASE, null);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
		assertThat(response.getBody().get("message").asText()).contains("inconsistent");
		assertStored(original);
		assertStock("P1", 1, 2);
	}

	@Test
	void restockPreservesRoomToReleaseAtIntegerLimit() {
		create("P1", 3);
		reserve();
		assertThat(post(RESTOCK, new RestockRequest(Integer.MAX_VALUE - 3)).getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(post(RESTOCK, new RestockRequest(1)).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
		assertStock("P1", Integer.MAX_VALUE - 3, 3);
		assertThat(post(RELEASE, null).getStatusCode()).isEqualTo(HttpStatus.OK);
		assertStock("P1", Integer.MAX_VALUE, 0);
	}

	@Test
	void validatesAllReservationFields() {
		create("P1", 10);
		for (var invalid : List.of(Map.of(), Map.of("productId", "P1", "quantity", 1),
				Map.of("orderId", 101, "quantity", 1), Map.of("orderId", 101, "productId", "P1"),
				new CreateReservationRequest(0L, "P1", 1), new CreateReservationRequest(-1L, "P1", 1),
				new CreateReservationRequest(101L, "P1", 0), new CreateReservationRequest(101L, "P1", -1),
				new CreateReservationRequest(101L, " ", 1), new CreateReservationRequest(101L, "P/1", 1),
				new CreateReservationRequest(101L, "a".repeat(101), 1),
				Map.of("orderId", 101, "productId", "P1", "quantity", 1.5))) {
			assertThat(post(RESERVATIONS, invalid).getStatusCode()).as("%s", invalid).isEqualTo(HttpStatus.BAD_REQUEST);
		}
		assertCount(0);
		assertStock("P1", 10, 0);
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "-1", "0", "9223372036854775808"})
	void invalidIdsIdentifyTheOrder(String id) {
		String path = RESERVATIONS + "/" + id;
		for (var response : List.of(client.getForEntity(path, JsonNode.class), post(path + "/release", null))) {
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
			assertThat(response.getBody().get("message").asText()).isEqualTo("Order ID must be a positive integer");
		}
	}

	@Test
	void simultaneousIdenticalRequestsReserveOnce() throws Exception {
		create("P1", 3);
		var responses = postTogether(RESERVATIONS, REQUEST, REQUEST);
		assertThat(responses).extracting(ResponseEntity::getStatusCode)
				.containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.OK);
		assertThat(responses.getFirst().getBody()).isEqualTo(responses.getLast().getBody());
		assertStored(responses.getFirst().getBody());
		assertStock("P1", 0, 3);
	}

	@Test
	void simultaneousReleasesRestoreOnce() throws Exception {
		create("P1", 6);
		reserve();
		var responses = postTogether(RELEASE, null, null);
		assertThat(responses).allSatisfy(response -> {
			assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
			assertThat(response.getBody().get("status").asText()).isEqualTo("RELEASED");
		});
		assertThat(responses.getFirst().getBody()).isEqualTo(responses.getLast().getBody());
		assertStored(responses.getFirst().getBody());
		assertStock("P1", 6, 0);
	}

	@Test
	void differentOrdersCompeteForLastUnit() throws Exception {
		create("P1", 1);
		var responses = postTogether(RESERVATIONS, new CreateReservationRequest(101L, "P1", 1),
				new CreateReservationRequest(102L, "P1", 1));
		assertThat(responses).extracting(ResponseEntity::getStatusCode)
				.containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
		int winner = responses.getFirst().getStatusCode() == HttpStatus.CREATED ? 0 : 1;
		assertThat(responses.get(winner).getBody().get("orderId").asLong()).isEqualTo(101L + winner);
		assertStored(responses.get(winner).getBody());
		assertStock("P1", 0, 1);
	}

	@Test
	void conflictingRequestsMoveOnlyWinningProduct() throws Exception {
		create("P1", 5);
		create("P2", 5);
		var responses = postTogether(RESERVATIONS, REQUEST, new CreateReservationRequest(101L, "P2", 2));
		assertThat(responses).extracting(ResponseEntity::getStatusCode)
				.containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
		boolean firstWon = responses.getFirst().getStatusCode() == HttpStatus.CREATED;
		assertStored(responses.get(firstWon ? 0 : 1).getBody());
		assertStock("P1", firstWon ? 2 : 5, firstWon ? 3 : 0);
		assertStock("P2", firstWon ? 5 : 3, firstWon ? 0 : 2);
	}

	@Test
	void migrationEnforcesStockAndReservationConstraints() {
		create("P1", Integer.MAX_VALUE);
		assertThatThrownBy(() -> jdbc.update("UPDATE inventory SET reserved_quantity = 1"))
				.isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("inventory_total_stock_limit");
		String insert = """
				INSERT INTO inventory_reservations (order_id, product_id, quantity, status, created_at, updated_at)
				VALUES (?, ?, ?, ?, now(), now())
				""";
		assertThatThrownBy(() -> jdbc.update(insert, 0, "P1", 1, "RESERVED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(insert, 1, "P1", 0, "RESERVED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(insert, 1, "P1", 1, "UNKNOWN"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(insert, 1, "missing", 1, "RESERVED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		reserve();
		assertThatThrownBy(() -> jdbc.update(insert, 101, "P1", 1, "RESERVED"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("DELETE FROM inventory WHERE product_id = 'P1'"))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertCount(1);
	}

	private void create(String productId, int quantity) {
		assertThat(post(INVENTORY, new CreateInventoryRequest(productId, quantity)).getStatusCode())
				.isEqualTo(HttpStatus.CREATED);
	}

	private JsonNode reserve() {
		var response = post(RESERVATIONS, REQUEST);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
		return response.getBody();
	}

	private ResponseEntity<JsonNode> post(String path, Object body) {
		return client.postForEntity(path, body, JsonNode.class);
	}

	private void assertStock(String productId, int available, int reserved) {
		var stock = jdbc.queryForMap("SELECT available_quantity, reserved_quantity FROM inventory WHERE product_id = ?",
				productId);
		assertThat(stock).containsEntry("available_quantity", available).containsEntry("reserved_quantity", reserved);
	}

	private void assertCount(int count) {
		assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_reservations", Integer.class)).isEqualTo(count);
	}

	private void assertStored(JsonNode expected) {
		assertCount(1);
		jdbc.queryForObject("SELECT * FROM inventory_reservations", (row, index) -> {
			assertThat(row.getLong("order_id")).isEqualTo(expected.get("orderId").asLong());
			assertThat(row.getString("product_id")).isEqualTo(expected.get("productId").asText());
			assertThat(row.getInt("quantity")).isEqualTo(expected.get("quantity").asInt());
			assertThat(row.getString("status")).isEqualTo(expected.get("status").asText());
			assertThat(row.getTimestamp("created_at").toInstant()).isEqualTo(Instant.parse(expected.get("createdAt").asText()));
			assertThat(row.getTimestamp("updated_at").toInstant()).isEqualTo(Instant.parse(expected.get("updatedAt").asText()));
			return true;
		});
	}

	private List<ResponseEntity<JsonNode>> postTogether(String path, Object first, Object second) throws Exception {
		var start = new CyclicBarrier(2);
		var executor = Executors.newVirtualThreadPerTaskExecutor();
		try {
			var a = executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return post(path, first);
			});
			var b = executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return post(path, second);
			});
			return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
		} finally {
			executor.shutdownNow();
		}
	}
}
