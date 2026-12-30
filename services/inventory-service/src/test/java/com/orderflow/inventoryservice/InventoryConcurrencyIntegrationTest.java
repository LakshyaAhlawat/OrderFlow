package com.orderflow.inventoryservice;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.orderflow.inventoryservice.dto.CreateInventoryRequest;
import com.orderflow.inventoryservice.dto.CreateReservationRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
@ActiveProfiles("test")
@Timeout(120)
class InventoryConcurrencyIntegrationTest {

	private static final int WORKERS = 100;
	private static final int STOCK = 10;
	private static final String INVENTORY = "/api/v1/inventory";
	private static final String RESERVATIONS = INVENTORY + "/reservations";
	private static final CreateReservationRequest ORDER = new CreateReservationRequest(101L, "P1", 3);

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private ObjectMapper mapper;

	// HTTP/1.1 permits a separate connection per in-flight request.
	private final ExecutorService httpTasks = Executors.newVirtualThreadPerTaskExecutor();
	private final HttpClient client = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.executor(httpTasks)
			.connectTimeout(Duration.ofSeconds(10))
			.build();

	@BeforeEach
	void clearInventory() {
		jdbc.update("DELETE FROM inventory_reservations");
		jdbc.update("DELETE FROM inventory");
	}

	@AfterEach
	void closeClient() throws InterruptedException {
		try {
			client.shutdownNow();
			assertThat(client.awaitTermination(Duration.ofSeconds(5))).isTrue();
		} finally {
			stop(httpTasks);
		}
	}

	@Test
	void flashSale() throws Exception {
		create("P1");
		var results = runTogether(i -> new CreateReservationRequest(i + 1L, "P1", 1), RESERVATIONS);

		assertSoldOut(results, "P1", 90);
		assertReservationCount(10);
	}

	@Test
	void concurrentIdempotency() throws Exception {
		create("P1");
		var results = runTogether(i -> ORDER, RESERVATIONS);

		assertResponses(results, "P1", Map.of(201, 1L, 200, 99L), "RESERVED");
		assertStock("P1", 7, 3);
		assertThat(storedOrders("P1", 3, "RESERVED")).containsExactly(ORDER.orderId());
		assertReservationCount(1);
	}

	@Test
	void concurrentRelease() throws Exception {
		create("P1");
		assertThat(post(RESERVATIONS, ORDER).statusCode()).isEqualTo(201);
		assertStock("P1", 7, 3);
		var results = runTogether(i -> ORDER, RESERVATIONS + "/" + ORDER.orderId() + "/release");

		assertResponses(results, "P1", Map.of(200, 100L), "RELEASED");
		assertStock("P1", 10, 0);
		assertThat(storedOrders("P1", 3, "RELEASED")).containsExactly(ORDER.orderId());
		assertReservationCount(1);
	}

	@Test
	void independentProducts() throws Exception {
		create("P1");
		create("P2");
		var results = runTogether(i -> new CreateReservationRequest(i + 1L, i % 2 == 0 ? "P1" : "P2", 1),
				RESERVATIONS);

		assertSoldOut(results, "P1", 40);
		assertSoldOut(results, "P2", 40);
		assertReservationCount(20);
	}

	private record Result(CreateReservationRequest order, int status, JsonNode body) {
	}

	private List<Result> runTogether(IntFunction<CreateReservationRequest> orders, String path) throws Exception {
		var ready = new CountDownLatch(WORKERS);
		var start = new CountDownLatch(1);
		ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
		try {
			List<Future<Result>> futures = new ArrayList<>();
			for (int i = 0; i < WORKERS; i++) {
				var order = orders.apply(i);
				var request = request(path, path.equals(RESERVATIONS) ? order : null);
				futures.add(workers.submit(() -> {
					ready.countDown();
					if (!start.await(15, TimeUnit.SECONDS)) {
						throw new IllegalStateException("Timed out waiting for the start signal");
					}
					var response = send(request);
					return new Result(order, response.statusCode(), mapper.readTree(response.body()));
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).as("All workers ready").isTrue();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
			start.countDown();
			List<Result> results = new ArrayList<>();
			for (var future : futures) {
				results.add(future.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS));
			}
			return results;
		} finally {
			stop(workers);
		}
	}

	private static void stop(ExecutorService executor) throws InterruptedException {
		executor.shutdownNow();
		assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).as("Executor terminated").isTrue();
	}

	private void create(String productId) throws IOException, InterruptedException {
		assertThat(post(INVENTORY, new CreateInventoryRequest(productId, STOCK)).statusCode()).isEqualTo(201);
	}

	private HttpResponse<String> post(String path, Object body) throws IOException, InterruptedException {
		return send(request(path, body));
	}

	private HttpRequest request(String path, Object body) throws IOException {
		var publisher = body == null ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body));
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.timeout(Duration.ofSeconds(30))
				.header("Content-Type", "application/json")
				.POST(publisher).build();
	}

	private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private void assertSoldOut(List<Result> results, String productId, long rejected) {
		var productResults = results.stream().filter(r -> productId.equals(r.order().productId())).toList();
		assertResponses(productResults, productId, Map.of(201, 10L, 409, rejected), "RESERVED");
		assertStock(productId, 0, 10);
		var winners = productResults.stream().filter(r -> r.status() == 201).map(r -> r.order().orderId()).toList();
		assertThat(storedOrders(productId, 1, "RESERVED")).containsExactlyInAnyOrderElementsOf(winners);
	}

	private void assertResponses(List<Result> results, String productId, Map<Integer, Long> expected, String status) {
		var counts = results.stream().collect(Collectors.groupingBy(Result::status, Collectors.counting()));
		System.out.printf("%s HTTP counts %s%n", productId, counts);
		assertThat(counts).as(productId).isEqualTo(expected);
		for (var result : results) {
			var body = result.body();
			if (result.status() == 409) {
				assertThat(body.path("message").asText()).isEqualTo("Insufficient stock for product " + productId);
			} else {
				assertThat(body.path("orderId").asLong()).isEqualTo(result.order().orderId());
				assertThat(body.path("productId").asText()).isEqualTo(productId);
				assertThat(body.path("quantity").asInt()).isEqualTo(result.order().quantity());
				assertThat(body.path("status").asText()).isEqualTo(status);
			}
		}
	}

	private void assertStock(String productId, int expectedAvailable, int expectedReserved) {
		var stock = jdbc.queryForMap("SELECT available_quantity, reserved_quantity FROM inventory WHERE product_id = ?",
				productId);
		System.out.printf("%s DB stock %s%n", productId, stock);
		int available = (int) stock.get("available_quantity");
		int reserved = (int) stock.get("reserved_quantity");
		assertThat(available).isNotNegative().isEqualTo(expectedAvailable);
		assertThat(reserved).isNotNegative().isEqualTo(expectedReserved);
		assertThat(available + reserved).isEqualTo(STOCK);
	}

	private List<Long> storedOrders(String productId, int quantity, String status) {
		return jdbc.queryForList("""
				SELECT order_id FROM inventory_reservations
				WHERE product_id = ? AND quantity = ? AND status = ?
				""", Long.class, productId, quantity, status);
	}

	private void assertReservationCount(int expected) {
		assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_reservations", Integer.class)).isEqualTo(expected);
	}
}
