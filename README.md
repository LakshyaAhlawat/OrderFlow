# OrderFlow

OrderFlow is an event-driven platform for managing orders and coordinating fulfillment across distributed services.

**Under development.** The Order Service creates and retrieves orders using PostgreSQL. All new orders start as `PENDING`. The Inventory Service tracks stock, restocks products, and reserves and releases units by order ID. Event publishing, fulfillment, and the remaining services are planned.

## Run the Order Service locally

Use Windows PowerShell, JDK 21, and Docker Desktop running Linux containers. Start in the repository root. The Maven Wrapper downloads Maven automatically.

### Configure PostgreSQL

Create the local configuration once. This command preserves any existing `.env`.

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env
```

Set `POSTGRES_USER` and `POSTGRES_PASSWORD` for orders and `INVENTORY_POSTGRES_USER` and `INVENTORY_POSTGRES_PASSWORD` for inventory. Compose validates all four variables even when starting one database. Use separate credentials with simple lowercase usernames and long, random alphanumeric passwords. Use unquoted values with no spaces around `=` so both Compose and Spring read them identically. Keep `.env` private. Existing shell environment variables take precedence, so clear any conflicting values before starting.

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

## Run the Inventory Service locally

The Inventory Service manages one stock record per product and one reservation per order. Reserved quantity starts at zero. The service runs independently of the Order Service.

### Configure and start PostgreSQL

Use JDK 21 and Docker Desktop with Linux containers. Follow [Configure PostgreSQL](#configure-postgresql) above from the repository root. If you already have a root `.env`, add `INVENTORY_POSTGRES_USER` and `INVENTORY_POSTGRES_PASSWORD` without replacing your order credentials.

PostgreSQL 16 serves `orderflow_inventory` at `127.0.0.1:5434`. The `inventory-db-data` volume stores inventory separately from orders. Credentials initialize the database on first use.

```powershell
docker compose config --quiet
docker compose up -d --wait inventory-db
Set-Location .\services\inventory-service
.\mvnw.cmd spring-boot:run
```

Flyway creates the inventory table and Hibernate validates it. Check health in a second PowerShell window with `Invoke-RestMethod http://localhost:8082/actuator/health`. Press Ctrl+C to stop the application. From the root, `docker compose stop inventory-db` stops PostgreSQL and keeps the volume.

### Inventory API

| Method | Path | Success |
| --- | --- | --- |
| POST | `/api/v1/inventory` | 201 with the new record and its location |
| GET | `/api/v1/inventory/{productId}` | 200 with one record |
| GET | `/api/v1/inventory` | 200 sorted by ascending product ID |
| POST | `/api/v1/inventory/{productId}/restock` | 200 with the updated record |

Use the same case-sensitive product ID for creation, lookup, restocking, and reservation. Inventory accepts 1 to 100 ASCII letters, digits, hyphens, or underscores. Spaces, slashes, and other punctuation are invalid. The initial quantity must be a nonnegative integer.

```json
{"productId":"MACBOOK-PRO","quantity":10}
```

Restock it with a positive integer quantity.

```json
{"quantity":5}
```

```powershell
$url = 'http://localhost:8082/api/v1/inventory'
Invoke-RestMethod -Method Post -Uri $url -ContentType 'application/json' -Body '{"productId":"MACBOOK-PRO","quantity":10}'
Invoke-RestMethod "$url/MACBOOK-PRO"
Invoke-RestMethod -Method Post -Uri "$url/MACBOOK-PRO/restock" -ContentType 'application/json' -Body '{"quantity":5}'
Invoke-RestMethod $url
```

Invalid requests return 400. Missing products return 404. Duplicate creation and restocks that would push available plus reserved stock above 2,147,483,647 units return 409 and leave stock unchanged.

### Reserve and release stock

Each order can reserve **one product**. The caller supplies a positive 64-bit order ID and a positive integer quantity. Inventory stores the order ID locally without contacting the Order Service. Use a fresh order ID for a new reservation.

| Method | Path | Success |
| --- | --- | --- |
| POST | `/api/v1/inventory/reservations` | 201 with a `Location` header on creation, 200 on an identical retry |
| GET | `/api/v1/inventory/reservations/{orderId}` | 200 with the current reservation |
| POST | `/api/v1/inventory/reservations/{orderId}/release` | 200 with the released reservation, including repeat releases |

Example reservation request for a product with at least three available units

```json
{"orderId":101,"productId":"MACBOOK-PRO","quantity":3}
```

Run these commands after the inventory example above. Release needs no body and always uses the stored quantity.

```powershell
$reservations = "$url/reservations"
$body = '{"orderId":101,"productId":"MACBOOK-PRO","quantity":3}'
Invoke-RestMethod -Method Post -Uri $reservations -ContentType 'application/json' -Body $body
Invoke-RestMethod "$reservations/101"
Invoke-RestMethod "$url/MACBOOK-PRO"
Invoke-RestMethod -Method Post -Uri "$reservations/101/release"
Invoke-RestMethod "$url/MACBOOK-PRO"
```

The first reservation moves three units from available to reserved and records `RESERVED`. Release moves the same units back and retains the record as `RELEASED`. This state is final. An identical reservation retry returns the current record, even after release. Retries leave stock and timestamps unchanged.

- **400** indicates invalid input, including an invalid order ID.
- **404** indicates a missing product for a new order or a missing reservation on lookup or release.
- **409** indicates insufficient stock or reuse of an order ID with a different product or quantity. A conflicting order takes precedence even if the new product is unknown. After insufficient stock, restock and retry the original request.
- **500** indicates an internal failure, including a mismatch between the reservation and reserved stock during release.

Each reserve or release runs in one PostgreSQL transaction at `READ COMMITTED` isolation. The order ID primary key lets only one insert claim an order. A conditional stock update moves units only when enough are available. If the update fails, the transaction rolls back the claim. On release, only the transaction that changes `RESERVED` to `RELEASED` restores units. If restoration fails, the status change rolls back. Lookup uses a read-only transaction.

Flyway V2 adds the reservation table and enforces the combined stock limit using 64-bit arithmetic. A foreign key prevents deleting products referenced by active or released reservations.

### Run the Inventory Service tests

From the repository root with Docker running, use the Maven Wrapper. The test profile skips the root `.env` import. Testcontainers supplies isolated PostgreSQL 16 databases.

```powershell
Set-Location .\services\inventory-service
.\mvnw.cmd clean verify
```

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
