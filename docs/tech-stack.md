# Technology stack

Recorded on 2026-11-07 from the user-provided `Event_Ticket_Booking_SpringBoot_Blueprint.docx` and subsequent MVP scope decisions. This is the agreed implementation direction. The walking skeleton ([#12](https://github.com/BuiTranTien/ticket-booking/issues/12)) implemented it and resolved the open choices below.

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

The MVP uses seeded Venues, Events, and Shows, a customer-facing browser demo, mock payment (VNPay sandbox since [ADR 0010](adr/0010-vnpay-sandbox-payment.md)), and in-app QR tickets. Organizer tools, admin dashboards, email delivery, and public deployment are outside the first-release scope.

## Post-MVP additions

Agreed on 2026-11-23 for phase 1 of the [roadmap](roadmap.md): registration, Roles with Organizer and Admin tools ([ADR 0006](adr/0006-accounts-with-one-role.md), [ADR 0007](adr/0007-organizer-managed-catalogue.md)), Order history, and email. Public deployment is still out of scope. Venues and their seat layouts still come only from the seed.

| Area | Technology |
| --- | --- |
| Email | Spring Boot mail (`spring-boot-starter-mail`) over SMTP, sent from an outbox after commit ([ADR 0008](adr/0008-order-confirmation-outbox.md)); Mailpit in Docker Compose locally and in the demo |
| Event images | An image store behind one interface: a Docker volume served by nginx by default, Cloudinary (its Java SDK) when `CLOUDINARY_URL` is set ([ADR 0009](adr/0009-event-image-storage.md)) |
| Frontend routing | React Router, replacing `frontend/src/navigation.ts` once Organizer and Admin screens need route guards and nested layouts |
| Payment | VNPay PAY sandbox: signed payment URL, IPN, `querydr` reconciliation and the refund API, with Refunds sent from an outbox after commit; the mock gateway stays for tests and the demo, chosen by configuration ([ADR 0010](adr/0010-vnpay-sandbox-payment.md)). Agreed on 2026-12-03; no real money and no public deployment |

Versions are chosen when each is first added and recorded under Resolved choices.

## Deferred technologies

| Technology | Planned role |
| --- | --- |
| Redis | Add after the PostgreSQL booking flow works; caching and temporary-hold TTL support |
| Kafka | Phase 2 asynchronous events and notifications |
| Microservices / Kubernetes | Consider only after the core modular monolith is stable |

Redis, Kafka, microservices, and Kubernetes are outside the first release, following the user's MVP scope agreement.

## Resolved choices

Decided on 2026-11-16 in [#12](https://github.com/BuiTranTien/ticket-booking/issues/12). No agreed technology was replaced.

| Choice | Decision | Why |
| --- | --- | --- |
| Database migration tool | Flyway, plain SQL migrations in `backend/src/main/resources/db/migration` | The stack keeps schema and constraints in SQL; Flyway runs SQL files as written. Tests use Flyway clean + migrate to start each test class from a fresh schema. |
| Backend build and package | Maven through the Maven wrapper (`backend/mvnw`); an executable Spring Boot jar, packaged into a Docker image | Spring Boot's default tooling; the wrapper pins the Maven version for CI and Docker builds. |
| Frontend build and package | npm with Vite; static files served by nginx, which also proxies `/api` to the backend | The smallest standard React + TypeScript toolchain; one origin for the browser avoids CORS. |
| Java | 21 (Eclipse Temurin in CI and Docker) | Agreed. |
| Spring Boot | 4.1.2 (Spring Framework 7, Hibernate 7, Jackson 3) | Current release line; 3.5 is past open-source support. |
| Flyway | Version managed by Spring Boot (12.x), with `flyway-database-postgresql` | Follows the Boot BOM. |
| API documentation | springdoc-openapi 3.2.0: OpenAPI at `/api/docs`, Swagger UI at `/api/docs/ui` | The springdoc line for Spring Boot 4; under `/api` so the frontend proxy reaches it. |
| PostgreSQL | 18 (`postgres:18-alpine`) in Docker Compose and Testcontainers | Same version locally and in tests. |
| Testcontainers | Version managed by Spring Boot (2.x), using `@ServiceConnection` | Follows the Boot BOM. |
| Node.js | 22 (CI and the frontend Docker build) | Current LTS line. |
| React / TypeScript / Vite | React 19.3, TypeScript 7.0, Vite 8.3 | Current releases. |
| CI | GitHub Actions: backend `./mvnw verify` (tests on the runner's Docker), frontend typecheck and build, then `docker compose build` | Build, test and package on every push. |
| JWT library | Spring Security's OAuth2 resource server (`spring-boot-starter-oauth2-resource-server`, Nimbus JOSE) issues and verifies access tokens; HS256 with a key generated at startup | Decided on 2026-11-17 in [#14](https://github.com/BuiTranTien/ticket-booking/issues/14). Part of Spring Security, so no extra library. One backend instance signs and verifies, so a shared or configured key is not needed; a restart only costs one refresh. |
| QR library for the browser | [`qrcode.react`](https://github.com/zpao/qrcode.react) 4.2.0, its `QRCodeSVG` component | Decided on 2026-11-19 in [#23](https://github.com/BuiTranTien/ticket-booking/issues/23). The browser draws each Ticket's QR from its Ticket code, so the server neither generates nor stores QR images. A React component with no runtime dependencies, supporting React 19; SVG stays sharp at full-screen size. |
| Session tokens in the browser | Access token in memory only; refresh token in an HttpOnly, SameSite=Strict cookie scoped to `/api/auth`, stored server-side as a SHA-256 hash with its session | Decided in #14. Reloads resume the session without exposing the refresh token to scripts; server-side session rows make logout immediate (ADR 0002). The cookie's `Secure` flag is off by default because the demo runs on plain HTTP; set `ticket-booking.auth.secure-cookie=true` behind HTTPS. |
| Email delivery | `spring-boot-starter-mail`, version managed by Spring Boot, sending plain text over SMTP from a `@Scheduled` outbox sender (every 5 s); Mailpit `axllent/mailpit:v1.32.0` in Docker Compose (web UI on port 8025) and, as a Testcontainers `GenericContainer`, in tests, read through its HTTP API | Decided on 2026-11-27 in [#42](https://github.com/BuiTranTien/ticket-booking/issues/42). The agreed choices of ADR 0008; Testcontainers has no Mailpit module, and the plain image with a fixed tag keeps tests and Compose on the same server. Retries wait one, two, four and eight minutes by the application Clock, so tests prove them by moving the Clock. |
| Roles | The access token carries the Account's Role (`role` claim), which becomes its one Spring Security authority; booking endpoints require `CUSTOMER`, `/api/organizer/**` requires `ORGANIZER` and `/api/admin/**` requires `ADMIN` (since [#44](https://github.com/BuiTranTien/ticket-booking/issues/44)) | Decided on 2026-11-27 in [#43](https://github.com/BuiTranTien/ticket-booking/issues/43). A Role never changes (ADR 0006), so a token cannot carry a stale one, and no request needs a lookup to authorize. |
| Event image store | Local store: files named by a random UUID in `ticket-booking.images.directory` (`IMAGES_DIRECTORY`; a Docker volume shared read-only with nginx, which serves `/images/`; the backend serves the same path for development and tests). Cloudinary: `com.cloudinary:cloudinary-http5` 2.4.0, chosen at startup when `CLOUDINARY_URL` is set. Uploads are multipart (`image` field), limited to 5 MB by Spring's multipart settings and nginx's `client_max_body_size`; the type is read from the file's signature | Decided on 2026-11-27 in [#43](https://github.com/BuiTranTien/ticket-booking/issues/43), implementing ADR 0009. The SDK's HttpClient 5 variant is its current one. Reading the signature instead of trusting the declared type or name refuses SVG and other files whatever they claim. |
| Frontend routing | [React Router](https://reactrouter.com) 8.5.3 (`react-router`, declarative mode: `BrowserRouter`, `Routes`, `Link`), replacing `frontend/src/navigation.ts`; path builders live in `frontend/src/paths.ts`, and booking, Organizer and Admin screens are guarded by Role | Decided on 2026-11-27 in [#43](https://github.com/BuiTranTien/ticket-booking/issues/43). The agreed library at its current major version, which supports React 19. Declarative mode keeps the screens' own data loading unchanged. |
| Demo profile | A Spring profile `demo` (`application-demo.yaml`) sets the Hold duration to one minute; `compose.demo.yaml` is a Compose override that activates it | Decided on 2026-11-19 in [#24](https://github.com/BuiTranTien/ticket-booking/issues/24). One minute is long enough to hold, check out and pay while narrating, and short enough to watch expiry live. A Compose override file works the same in every shell, unlike an environment variable. The default stays fifteen minutes (since [ADR 0010](adr/0010-vnpay-sandbox-payment.md)); every test but `DemoProfileTest` runs with the default and sets the Clock. |
| Payment Gateway | Picked once, at startup, by `PaymentGatewayConfiguration`: the mock gateway unless another gateway's settings are present, so with nothing configured (tests, Docker Compose, the demo) it is the mock gateway. Each Payment Attempt records its gateway (`payment_attempt.gateway`) and its view names it (`gateway`), so the payment page shows the mock buttons only for mock attempts. `POST /api/payment-attempts/{id}/confirm` is the mock gateway's own endpoint and exists only while it is picked; whichever gateway reports an outcome, `Payments.settle` records it by the same rules. VNPay will be picked only when its settings are present ([#59](https://github.com/BuiTranTien/ticket-booking/issues/59)) | Decided on 2026-12-04 in [#58](https://github.com/BuiTranTien/ticket-booking/issues/58), following the image store's pattern ([ADR 0009](adr/0009-event-image-storage.md)). Recording the gateway on the attempt keeps an attempt settled only by the gateway it was started on, even after the configuration changes. |
| Frontend styling and font | Plain CSS on design tokens (CSS custom properties, light and dark) in `frontend/src/styles.css`, with the shared components in `frontend/src/ui.tsx`; no UI or CSS framework. The font is Be Vietnam Pro, self-hosted through [`@fontsource/be-vietnam-pro`](https://fontsource.org/fonts/be-vietnam-pro) 5.3.0 (weights 400–800) | Decided on 2026-11-29 with the user for the frontend redesign. Plain CSS keeps the existing markup and needs no build step; Be Vietnam Pro covers Vietnamese diacritics, and self-hosting serves it from the app's own origin instead of a font CDN. |

## Open choices

- Further frontend supporting libraries: chosen when a feature first needs one, and recorded here. Routing is React Router since [#43](https://github.com/BuiTranTien/ticket-booking/issues/43) (see Resolved choices).

Use this stack when implementing. Resolve open choices explicitly and record the result here. Discuss replacement of an agreed technology with the user before making the change. Absence of application configuration does not mean the stack is undecided.

## Sources

- User-provided blueprint: `C:/Users/Admin/Downloads/Event_Ticket_Booking_SpringBoot_Blueprint.docx`, shared in the chat “Set up Wayfinder map”. This document captures its stack so future implementation does not depend on that external file remaining available.
- [Reserved-Seat Booking MVP](https://github.com/BuiTranTien/ticket-booking/issues/1).
