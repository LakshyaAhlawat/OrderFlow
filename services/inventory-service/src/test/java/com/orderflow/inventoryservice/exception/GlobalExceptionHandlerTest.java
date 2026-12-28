package com.orderflow.inventoryservice.exception;

import jakarta.validation.constraints.Positive;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

	@ParameterizedTest
	@ValueSource(strings = {"abc", "0", "-1", "9223372036854775808"})
	void identifiesOrderIdForConversionAndValidationErrors(String id) throws Exception {
		var mvc = MockMvcBuilders.standaloneSetup(new OrderIdTestController())
				.setControllerAdvice(new GlobalExceptionHandler()).build();

		mvc.perform(get("/orders/{orderId}", id))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Order ID must be a positive integer"));
	}

	@RestController
	static class OrderIdTestController {

		@GetMapping("/orders/{orderId}")
		public Long getOrder(@PathVariable @Positive Long orderId) {
			return orderId;
		}
	}
}
