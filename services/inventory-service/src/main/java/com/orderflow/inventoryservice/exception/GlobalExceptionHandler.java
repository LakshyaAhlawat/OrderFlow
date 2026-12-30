package com.orderflow.inventoryservice.exception;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.orderflow.inventoryservice.validation.ValidProductId;

@RestControllerAdvice
public class GlobalExceptionHandler {

	record ApiError(Instant timestamp, int status, String code, String message, String path,
			Map<String, String> errors) {
	}

	@ExceptionHandler({InventoryNotFoundException.class, ReservationNotFoundException.class})
	ResponseEntity<ApiError> notFound(RuntimeException ex, HttpServletRequest request) {
		return error(HttpStatus.NOT_FOUND,
				ex instanceof ReservationNotFoundException ? "RESERVATION_NOT_FOUND" : "INVENTORY_NOT_FOUND",
				ex.getMessage(), request, Map.of());
	}

	@ExceptionHandler(InventoryConsistencyException.class)
	ResponseEntity<ApiError> inconsistentStock(InventoryConsistencyException ex, HttpServletRequest request) {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "INVENTORY_INCONSISTENT", ex.getMessage(), request, Map.of());
	}

	@ExceptionHandler(InventoryConflictException.class)
	ResponseEntity<ApiError> conflict(InventoryConflictException ex, HttpServletRequest request) {
		return error(HttpStatus.CONFLICT, ex.getCode().name(), ex.getMessage(), request, Map.of());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ApiError> invalidFields(MethodArgumentNotValidException ex, HttpServletRequest request) {
		Map<String, String> fields = new LinkedHashMap<>();
		for (var field : ex.getBindingResult().getFieldErrors()) {
			fields.putIfAbsent(field.getField(), field.getDefaultMessage());
		}
		return error(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Inventory validation failed", request, fields);
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ApiError> invalidBody(HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_BODY",
				"Malformed JSON or invalid request fields", request, Map.of());
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<ApiError> invalidType(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", parameterMessage(ex.getName()), request, Map.of());
	}

	@ExceptionHandler(HandlerMethodValidationException.class)
	ResponseEntity<ApiError> invalidParameters(HandlerMethodValidationException ex, HttpServletRequest request) {
		Map<String, String> fields = new LinkedHashMap<>();
		for (var result : ex.getParameterValidationResults()) {
			String name = result.getMethodParameter().getParameterName();
			if (name != null) {
				fields.put(name, parameterMessage(name));
			}
		}
		String message = fields.size() == 1 ? fields.values().iterator().next() : "Invalid request parameters";
		return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", message, request, fields);
	}

	private String parameterMessage(String name) {
		return switch (name) {
			case "productId" -> ValidProductId.MESSAGE;
			case "orderId" -> "Order ID must be a positive integer";
			default -> "Invalid request parameter";
		};
	}

	@ExceptionHandler(org.springframework.dao.DataAccessException.class)
	ResponseEntity<ApiError> databaseError(HttpServletRequest request) {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "DATABASE_ERROR", "Unable to process inventory", request, Map.of());
	}

	private ResponseEntity<ApiError> error(HttpStatus status, String code, String message, HttpServletRequest request,
			Map<String, String> fields) {
		ApiError body = new ApiError(Instant.now(), status.value(), code, message, request.getRequestURI(), fields);
		return ResponseEntity.status(status).body(body);
	}
}
