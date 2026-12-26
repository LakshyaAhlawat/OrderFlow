# OrderFlow engineering guidelines

## Architecture and tools

- Keep OrderFlow in a monorepo. Each microservice must be independently deployable.
- Build backend services with Java 21 and Spring Boot. Use the Maven Wrapper for builds and tests.
- Use PostgreSQL for persistence and Apache Kafka for asynchronous communication.
- Build the frontend with React and TypeScript.
- Use Docker Compose for local infrastructure and AWS for cloud deployment.

## Code and tests

- Write clean, readable, maintainable code. Choose meaningful variable and method names.
- Keep solutions simple. Avoid unnecessary abstractions and overengineering.
- Use constructor-based dependency injection.
- Keep controllers, services, and repositories separate. Controllers handle HTTP requests, services implement business rules, and repositories handle persistence.
- Keep data transfer objects (DTOs) separate from persistence entities.
- Validate inputs at system boundaries. Handle exceptions consistently and return useful errors without exposing internal details.
- Write unit tests for business rules and integration tests for interactions with databases, Kafka, and other components where appropriate.
- Never hardcode credentials or secrets. Supply them through environment variables or a secrets manager.

## Scope and communication

- Implement only the explicitly requested task.
- Explain important architectural decisions and their trade-offs.
- Briefly explain unfamiliar technologies and annotations when introducing them.
- Do not commit, push, or change Git branches unless explicitly instructed.
