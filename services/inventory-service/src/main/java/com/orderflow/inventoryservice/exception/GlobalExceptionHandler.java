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

@RestControllerAdvice
public class GlobalExceptionHandler {

	record ApiError(Instant timestamp, int status, String message, String path, Map<String, String> errors) {
	}

	@ExceptionHandler(InventoryNotFoundException.class)
	ResponseEntity<ApiError> notFound(InventoryNotFoundException ex, HttpServletRequest request) {
		return error(HttpStatus.NOT_FOUND, ex.getMessage(), request, Map.of());
	}

	@ExceptionHandler(InventoryConflictException.class)
	ResponseEntity<ApiError> conflict(InventoryConflictException ex, HttpServletRequest request) {
		return error(HttpStatus.CONFLICT, ex.getMessage(), request, Map.of());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<ApiError> invalidFields(MethodArgumentNotValidException ex, HttpServletRequest request) {
		Map<String, String> fields = new LinkedHashMap<>();
		for (var field : ex.getBindingResult().getFieldErrors()) {
			fields.putIfAbsent(field.getField(), field.getDefaultMessage());
		}
		return error(HttpStatus.BAD_REQUEST, "Inventory validation failed", request, fields);
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ApiError> invalidBody(HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "Malformed JSON or invalid request fields", request, Map.of());
	}

	@ExceptionHandler({MethodArgumentTypeMismatchException.class, HandlerMethodValidationException.class})
	ResponseEntity<ApiError> invalidId(HttpServletRequest request) {
		return error(HttpStatus.BAD_REQUEST, "Product ID must be nonblank and at most 100 characters", request, Map.of());
	}

	@ExceptionHandler(org.springframework.dao.DataAccessException.class)
	ResponseEntity<ApiError> databaseError(HttpServletRequest request) {
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "Unable to process inventory", request, Map.of());
	}

	private ResponseEntity<ApiError> error(HttpStatus status, String message, HttpServletRequest request,
			Map<String, String> fields) {
		ApiError body = new ApiError(Instant.now(), status.value(), message, request.getRequestURI(), fields);
		return ResponseEntity.status(status).body(body);
	}
}
