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
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
@Isolated("Other inventory API tests clear the shared Testcontainers tables")
@Timeout(120)
class InventoryConcurrencyIntegrationTest {

	private static final Logger log = LoggerFactory.getLogger(InventoryConcurrencyIntegrationTest.class);
	private static final AtomicLong NEXT_ORDER_ID = new AtomicLong(1_000_000);
	private static final int WORKERS = 100;
	private static final int STOCK = 10;
	private static final String INVENTORY = "/api/v1/inventory";
	private static final String RESERVATIONS = INVENTORY + "/reservations";

	private final long firstOrderId = NEXT_ORDER_ID.getAndAdd(WORKERS);
	private final String product = "sale-" + firstOrderId;
	private final String secondProduct = product + "-second";
	private final CreateReservationRequest repeatedOrder = new CreateReservationRequest(firstOrderId, product, 3);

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

	@AfterEach
	void clearScenario() {
		jdbc.update("DELETE FROM inventory_reservations WHERE product_id IN (?, ?)", product, secondProduct);
		jdbc.update("DELETE FROM inventory WHERE product_id IN (?, ?)", product, secondProduct);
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
		create(product);
		var results = runTogether(i -> new CreateReservationRequest(firstOrderId + i, product, 1), RESERVATIONS);

		assertSoldOut(results, product, 90);
		assertReservationCount(10);
	}

	@Test
	void concurrentIdempotency() throws Exception {
		create(product);
		var results = runTogether(i -> repeatedOrder, RESERVATIONS);

		assertResponses(results, product, Map.of(201, 1L, 200, 99L), "RESERVED");
		assertStock(product, 7, 3);
		assertThat(storedOrders(product, 3, "RESERVED")).containsExactly(repeatedOrder.orderId());
		assertReservationCount(1);
	}

	@Test
	void concurrentRelease() throws Exception {
		create(product);
		assertThat(post(RESERVATIONS, repeatedOrder).statusCode()).isEqualTo(201);
		assertStock(product, 7, 3);
		var results = runTogether(i -> repeatedOrder,
				RESERVATIONS + "/" + repeatedOrder.orderId() + "/release");

		assertResponses(results, product, Map.of(200, 100L), "RELEASED");
		assertStock(product, 10, 0);
		assertThat(storedOrders(product, 3, "RELEASED")).containsExactly(repeatedOrder.orderId());
		assertReservationCount(1);
	}

	@Test
	void independentProducts() throws Exception {
		create(product);
		create(secondProduct);
		var results = runTogether(
				i -> new CreateReservationRequest(firstOrderId + i, i % 2 == 0 ? product : secondProduct, 1),
				RESERVATIONS);

		assertSoldOut(results, product, 40);
		assertSoldOut(results, secondProduct, 40);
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
		log.info("productId={} HTTP counts={}", productId, counts);
		assertThat(counts).as(productId).isEqualTo(expected);
		for (var result : results) {
			var body = result.body();
			if (result.status() == 409) {
				assertThat(body.path("code").asText()).isEqualTo("INSUFFICIENT_STOCK");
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
		log.info("productId={} DB stock={}", productId, stock);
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
		assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_reservations WHERE product_id IN (?, ?)",
				Integer.class, product, secondProduct)).isEqualTo(expected);
	}
}
