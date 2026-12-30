package com.orderflow.inventoryservice;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class InventoryServiceApplication {

	public static void main(String[] args) {
		// PostgreSQL may reject legacy time zone aliases supplied by the host JVM.
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(InventoryServiceApplication.class, args);
	}

}
