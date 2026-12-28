# OrderFlow

OrderFlow is an event-driven platform for managing orders and coordinating fulfillment across distributed services.

**Under development.** The Order Service creates and retrieves orders using PostgreSQL. All new orders start as `PENDING`. Event publishing, fulfillment, and the remaining services are planned.

## Run the Order Service locally

Use Windows PowerShell, JDK 21, and Docker Desktop running Linux containers. Start in the repository root. The Maven Wrapper downloads Maven automatically.

### Configure PostgreSQL

Create the local configuration once. This command preserves any existing `.env`.

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

Set `POSTGRES_USER` and `POSTGRES_PASSWORD` in the file and save it. Use a simple lowercase username and a long, random alphanumeric password. Use unquoted values with no spaces around `=` so both Compose and Spring read them identically. Keep `.env` private. Existing shell environment variables take precedence, so clear any conflicting values before starting.

Compose loads the root `.env` automatically. Spring imports the same file as Java properties relative to the service directory. Start PostgreSQL 16 from the root.

```powershell
docker compose config --quiet
docker compose up -d --wait order-db
```

The database `orderflow_orders` listens on `127.0.0.1:5433`. The named volume retains data across restarts. PostgreSQL uses the supplied credentials when it first initializes the volume. Editing the file later does not change the stored database password.

### Start the application

```powershell
Set-Location .\services\order-service
.\mvnw.cmd spring-boot:run
```

Flyway applies migrations at startup and Hibernate validates the schema. The service uses UTC. Press Ctrl+C to stop it. To stop only this database while retaining its data, run `docker compose stop order-db` from the root.

### Try the API

In a second PowerShell window, run the following commands.

```powershell
Invoke-RestMethod http://localhost:8081/actuator/health
$url = 'http://localhost:8081/api/v1/orders'
$body = @{ customerId = 'CUST-101'; productId = 'PROD-101'; quantity = 2 } | ConvertTo-Json
$order = Invoke-RestMethod -Method Post -Uri $url -ContentType 'application/json' -Body $body
$order
Invoke-RestMethod "$url/$($order.id)"
Invoke-RestMethod $url
```

Creation returns HTTP 201 and a `Location` header. Supply only the three fields shown above. Both IDs must be nonblank and at most 100 characters, and quantity must be a positive integer. Listing returns newest orders first, with higher IDs first for equal timestamps. Invalid requests return 400 and absent orders return 404.

### Run the tests

From the repository root with Docker running, use the following commands.

```powershell
Set-Location .\services\order-service
.\mvnw.cmd clean verify
```

Testcontainers starts isolated PostgreSQL 16 instances for the integration tests. No local credentials, root `.env`, or running Compose database are required.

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
