package com.orderflow.inventoryservice;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT;

@SpringBootTest(webEnvironment = RANDOM_PORT)
@Import(PostgresTestConfiguration.class)
@ActiveProfiles("test")
class HealthEndpointIntegrationTest {

	@Test
	void healthReturnsOnlyUpStatus(@Autowired TestRestTemplate client) {
		var response = client.getForEntity("/actuator/health", JsonNode.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		var body = response.getBody();
		assertThat(body).isNotNull();
		assertThat(body.size()).isEqualTo(1);
		assertThat(body.path("status").asText()).isEqualTo("UP");
	}

}
