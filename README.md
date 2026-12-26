# OrderFlow

OrderFlow is an event-driven platform for managing orders and coordinating fulfillment across distributed services.

**Under development.** The architecture and services described below are planned. No application code has been implemented yet.

## Business problem

An order can arrive just as an item sells out, or a payment can fail after stock has been reserved. Fulfillment teams need to know which steps succeeded, what still needs attention, and what to tell the customer. OrderFlow aims to track those outcomes throughout the order lifecycle.

## Planned architecture

A React frontend will connect to backend microservices maintained in one monorepo. Each service will be independently deployable. Services will publish and consume events through Apache Kafka so that each can process work at its own pace.

For example, when the Order service accepts an order, it will publish an event. The Inventory service can then check stock and report whether it reserved the items. The Order service will use that outcome to update the order status.

## Planned services

| Service | Responsibility |
| --- | --- |
| Order | Accept orders and track their status through fulfillment. |
| Inventory | Check availability, reserve items, and release unused reservations. |
| Payment | Process payments and report successful or failed attempts. |
| Notification | Send customers updates when an order's status changes. |

## Planned technology stack

| Area | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot, Maven Wrapper |
| Persistence | PostgreSQL |
| Asynchronous messaging | Apache Kafka |
| Frontend | React, TypeScript |
| Local infrastructure | Docker Compose |
| Cloud deployment | AWS |
