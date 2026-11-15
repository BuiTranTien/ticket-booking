# Technology stack

Recorded on 2026-11-07 from the user-provided `Event_Ticket_Booking_SpringBoot_Blueprint.docx` and subsequent MVP scope decisions. This is the agreed implementation direction; application code has not yet been implemented.

## MVP stack

| Area | Technology |
| --- | --- |
| Backend language | Java 21 |
| Backend framework | Spring Boot |
| Persistence | JPA / Hibernate |
| Database | PostgreSQL; SQL for schema, constraints, and queries |
| Frontend | React + TypeScript |
| Security | Spring Security; blueprint specifies JWT access tokens, refresh tokens, and BCrypt |
| Request validation | Jakarta Bean Validation |
| Tests | JUnit and Testcontainers with real PostgreSQL; integration and concurrency tests |
| Local environment | Docker and Docker Compose |
| CI | GitHub Actions for build, test, and package |
| API documentation | Swagger / OpenAPI |

Start with a modular monolith organized by feature. PostgreSQL is the source of truth for seat inventory. Implement seat holds using database transactions and pessimistic row locking first, with integration tests proving competing holds, expiry during checkout, and idempotent payment confirmation.

The MVP uses seeded Venues, Events, and Shows, a customer-facing browser demo, mock payment, and in-app QR tickets. Organizer tools, admin dashboards, email delivery, and public deployment are outside the first-release scope.

## Deferred technologies

| Technology | Planned role |
| --- | --- |
| Redis | Add after the PostgreSQL booking flow works; caching and temporary-hold TTL support |
| Kafka | Phase 2 asynchronous events and notifications |
| Microservices / Kubernetes | Consider only after the core modular monolith is stable |

Redis, Kafka, microservices, and Kubernetes are outside the first release, following the user's MVP scope agreement.

## Open choices

- Database migration tool: Flyway or Liquibase; the blueprint lists alternatives without selecting one.
- Versions other than Java 21, build/package tools, QR library, and frontend supporting libraries remain unspecified.
- Detailed customer access and authentication behavior remains subject to the customer-access decision ticket; the security technologies above preserve the blueprint direction.

Use this stack when implementing. Resolve open choices explicitly and record the result here. Discuss replacement of an agreed technology with the user before making the change. Absence of application configuration does not mean the stack is undecided.

## Sources

- User-provided blueprint: `C:/Users/Admin/Downloads/Event_Ticket_Booking_SpringBoot_Blueprint.docx`, shared in the chat “Set up Wayfinder map”. This document captures its stack so future implementation does not depend on that external file remaining available.
- [Reserved-Seat Booking MVP](https://github.com/BuiTranTien/ticket-booking/issues/1).
