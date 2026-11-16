# Ticket Booking

A local reserved-seat booking demo: a Spring Boot modular monolith on PostgreSQL with a React and TypeScript browser app. See [the technology stack](docs/tech-stack.md), [the glossary](GLOSSARY.md), [the ADRs](docs/adr) and [the verification cases](docs/verification-cases.md).

## Run locally

Requires Docker.

```bash
docker compose up --build
```

- Browser app: http://localhost:8081
- API documentation: http://localhost:8081/api/docs/ui (OpenAPI JSON at `/api/docs`)

Reset all data by recreating the database volume: `docker compose down -v`, then start again.

## Develop

Backend (Java 21; tests start PostgreSQL through Testcontainers, so Docker must be running):

```bash
cd backend && ./mvnw verify
```

Frontend (Node.js 22; the dev server proxies `/api` to a backend on port 8080):

```bash
cd frontend && npm ci && npm run dev
```

## Integration test harness

Backend tests live in `backend/src/test/java`, with shared support in `com.ticketbooking.support`:

- `@IntegrationTest` runs the application on a random port against Testcontainers PostgreSQL and starts each test class from a freshly migrated and seeded schema.
- `ApiClient` drives the running application over HTTP; `JdbcClient` gives direct SQL assertions.
- `MutableClock` replaces the application `Clock`. Set or advance it; never sleep to wait for a deadline.
- `SqlInvariants` checks the six shared invariants from the verification cases.
- `Race` runs race cases: 20 repetitions on fresh data, 10 threads released by a start barrier, invariants asserted after each repetition.
