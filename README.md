# Ticket Booking

A local reserved-seat booking demo: a Spring Boot modular monolith on PostgreSQL with a React and TypeScript browser app. See [the technology stack](docs/tech-stack.md), [the glossary](GLOSSARY.md), [the ADRs](docs/adr) and [the verification cases](docs/verification-cases.md).

## Run locally

Requires Docker.

```bash
docker compose up --build
```

- Browser app: http://localhost:8081
- API documentation: http://localhost:8081/api/docs/ui (OpenAPI JSON at `/api/docs`)
- Mailpit, where the emails the application sends arrive: http://localhost:8025

### Browser demo

[The browser demo script](docs/demo.md) shows the headline races in two windows, with SQL queries to confirm each step. It runs with the `demo` profile, which makes a Hold last one minute instead of fifteen so expiry can be watched live:

```bash
docker compose -f compose.yaml -f compose.demo.yaml up --build
```

Reset all data by recreating the database volume: `docker compose down -v`, then start again. This restores all 460 ShowSeats and the demo accounts. A database created before a feature added seed data (such as the demo accounts) needs this reset too, because seeding runs only on an empty database.

### Catalogue

Anyone can browse without signing in ([ADR 0002](docs/adr/0002-customer-access.md)). The home page lists the Published Events that still have a Show that has not ended (`GET /api/events`), searchable by keyword, Genre, city and Venue-local dates; `GET /api/cities` gives the cities. An Event's page (`/events/{id}`) keeps that search in its URL and lists only the matching Shows, from `GET /api/events/{eventId}`, which takes the same filters and answers Not Found for a Draft or unknown Event and for one with no matching Show. A Show's page has its seat map (`GET /api/shows/{showId}`).

### Demo accounts

Browsing needs no account. Booking actions need a Customer: one of the two seeded ones below, which have equal privileges, or one registered from **Register** in the header (an email, a password of at least 8 characters and a full name; registering signs you straight in). There is no email verification or password recovery.

Every Account has one Role ([ADR 0006](docs/adr/0006-accounts-with-one-role.md)). Only Customers book: an Organizer or Admin gets 403 from the Hold, Order, payment and Ticket endpoints. Organizers manage their own Events; the Admin comes only from the seed and creates further Organizers.

| Email | Password | Role |
| --- | --- | --- |
| `customer1@example.com` | `customer1-password` | Customer |
| `customer2@example.com` | `customer2-password` | Customer |
| `organizer1@example.com` | `organizer1-password` | Organizer: Event 1 (Hòa nhạc Mùa Thu), the Sports Event and the Event of Genre Other |
| `organizer2@example.com` | `organizer2-password` | Organizer: Event 2 (Kịch: Chuyến tàu đêm), the Conference and the Draft Event |
| `admin@example.com` | `admin-password` | Admin |

A Session lasts seven days from signing in and survives reloads; logging out ends it at once in that browser only. Changing the password from the account page (the email in the header) ends every other Session of that account at once, while the browser it was changed from stays signed in.

A signed-in Customer can hold up to six seats of one Show for fifteen minutes (one minute with the `demo` profile), set by `ticket-booking.hold.duration` (an ISO-8601 duration such as `PT15M`). Reloading, another tab or another device shows the same Hold and countdown, and cancelling it releases the seats at once.

The Customer can change a Hold's seats, remove one of them, or move the Hold to another Show; the new seats are held and the old ones released together, and the deadline never changes. A change made from a tab that still shows an older version of the Hold is rejected, and that tab then shows the Hold as it is now.

Checking out turns the Hold into a Pending Order with the same seats and deadline and the prices and total locked; checking out again returns the same Order. Until it is paid, cancelled or expired, the Pending Order is the Customer's one reservation, so no other seats can be held. Its screen (`/orders/{id}`) shows the countdown after any reload, and cancelling the Order releases its seats at once.

Paying an Order goes through a mock gateway (`/payments/{id}`) that asks only whether the payment succeeds or fails; no card details are involved. Success makes the Order Paid and its seats Sold for good, issues one Ticket per seat with a short Ticket reference, frees the Customer's reservation slot and lands on the Tickets just issued (`/orders/{id}/tickets`).

A failed payment fails only that attempt: the Order stays Pending with its seats held until the same deadline, and the gateway offers to try again, as often as the Customer likes, or to cancel the Order. Cancelling a Pending Order rejects any payment still open for it, so a success confirmed afterwards does not pay it. A Paid Order cannot be cancelled.

After a successful payment the Customer gets one Order Confirmation email at their Account's email: the Order, its Event, Show and Venue, each seat with its Ticket reference, the total and a link to "My tickets". It never carries a Ticket code. The payment's transaction queues it in an outbox, and a background sender delivers it over SMTP once committed ([ADR 0008](docs/adr/0008-order-confirmation-outbox.md)), so a mail failure never affects the payment and a repeated confirmation never sends a second email. A failed send is retried four more times, one, two, four and eight minutes apart (`ticket-booking.order-confirmation.retry-delay` sets the first wait), and then marked Failed; there is no resend. Locally and in the demo the mail goes to Mailpit, which keeps it for reading at http://localhost:8025 instead of delivering it. The SMTP server is set by `MAIL_HOST` and `MAIL_PORT` (default `localhost:1025`, where `docker compose up` publishes Mailpit), and the link's base URL by `PUBLIC_URL` (default `http://localhost:8081`).

"My tickets" (`/tickets`, linked from the header) lists the signed-in Customer's own Tickets grouped by Show and Order, newest first, each with its seat, Ticket reference, status and QR. Opening one (`/tickets/{id}`) shows its QR full screen. The browser draws the QR from the secret Ticket code, which only the owner-only Ticket API returns; lists and URLs never carry it. A Ticket is always Valid; once its Show has started it is labelled "Show has taken place" and stays openable.

"My orders" (`/orders`, linked from the header) lists the signed-in Customer's own Orders in every status, newest first, ten to a page and optionally filtered by status, through `GET /api/orders`. Each shows its Event, Show and Venue, number of seats, total, status and when it was created, paid, cancelled or expired. A Pending Order past its deadline is listed as Expired by the server's clock, without anything having touched it. A Paid Order opens its Tickets; any other opens its Order screen.

### Organizer tools

An Organizer signs in and opens **My events** in the header (`/organizer`) to manage the Events it owns ([ADR 0007](docs/adr/0007-organizer-managed-catalogue.md)); another Organizer's Events answer Not Found. It can:

- create Events as Drafts and edit their name, description and Genre at any time (a Published Event keeps a description and Genre);
- upload an Event image, a JPEG, PNG or WebP of at most 5 MB ([ADR 0009](docs/adr/0009-event-image-storage.md)). By default it goes to the `event-images` Docker volume, which nginx serves under `/images/`; with `CLOUDINARY_URL` set in the environment it is uploaded to Cloudinary instead. Never commit that URL: it carries the API secret;
- schedule Shows at a seeded Venue with Standard and Premium prices, times local to the Venue, which creates one ShowSeat per Seat. Shows at one Venue never overlap and start in the future. A Show can be changed or removed only until its first Hold, even after that Hold has expired or been cancelled;
- publish an Event that has a name, description, Genre and a Show that has not started, and unpublish it at any time. Unpublishing stops new Holds only: existing Holds and Pending Orders run to their deadlines and Tickets stay valid;
- preview its Shows' seat maps, Drafts included;
- see Event Revenue: the totals of Paid Orders per Show, with tickets sold out of capacity and no Customer identities.

Events are never deleted. Every change writes one Audit Entry (`audit_entry`) in the same transaction: who, what, which Event or Show, when and a summary. Audit Entries are only ever inserted.

### Admin tools

The Admin signs in and opens **Dashboard**, **Accounts** or **Audit log** in the header (`/admin`, `/admin/accounts`, `/admin/audit`; [ADR 0006](docs/adr/0006-accounts-with-one-role.md)). Every `/api/admin/**` endpoint answers 403 to any other Role. The Admin can:

- see the dashboard (`GET /api/admin/dashboard`): Orders by status, a Pending Order counting as Expired from its deadline on; revenue across all Paid Orders; tickets sold per Show out of its capacity; Accounts by Role; and the number of Order Confirmations marked Failed ([ADR 0008](docs/adr/0008-order-confirmation-outbox.md)), which are never resent;
- create an Organizer with an email, a full name and a temporary password (`POST /api/admin/organizers`), which the Organizer signs in with and changes from its account page;
- lock and unlock any Account but an Admin (`POST /api/admin/accounts/{id}/lock` and `/unlock`). Locking ends all of the Account's Sessions at once and bars sign-in, which then answers 403 "This account is locked." Nothing else changes: its Holds and Pending Orders run to their deadlines, its Tickets stay valid and a locked Organizer's Published Events stay on sale. Unlocking lets it sign in again; its ended Sessions stay ended;
- list every Audit Entry, Organizers' and Admins', newest first and filtered by actor and action (`GET /api/admin/audit-entries`). Creating an Organizer, locking and unlocking each write one in the same transaction.

Roles never change, and Admins do not moderate or take over Events.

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

- `@IntegrationTest` runs the application on a random port against Testcontainers PostgreSQL and Mailpit and starts each test class from a freshly migrated and seeded schema and an empty mailbox. The background Order Confirmation sender is not scheduled there: a test calls `OrderConfirmationSender.sendDue()` to deliver the outbox when it chooses.
- `Mailbox` reads the emails Mailpit received through its HTTP API.
- `ApiClient` drives the running application over HTTP; `JdbcClient` gives direct SQL assertions.
- `TestCustomers` signs in the seeded Customers or creates extra ones; each sign-in is a `BrowserSession` that sends its access token and refresh cookie like a browser.
- `OwnershipIsolation` proves case A-02 for any Customer-owned resource: another Customer's resource and a nonexistent one get the identical Not Found.
- `MutableClock` replaces the application `Clock`. Set or advance it; never sleep to wait for a deadline.
- `SqlInvariants` checks the six shared invariants from the verification cases.
- `Race` runs race cases: 20 repetitions on fresh data, 10 threads released by a start barrier, invariants asserted after each repetition.
