# Verification cases

Decided on 2026-11-15 for [#8](https://github.com/BuiTranTien/ticket-booking/issues/8). This catalogue defines the automated PostgreSQL cases and the browser demo that prove the rules settled in #2–#7. Vocabulary follows [GLOSSARY.md](../GLOSSARY.md); the rules come from [ADR 0001](adr/0001-showseat-inventory.md) to [ADR 0005](adr/0005-reject-late-payment.md) and the resolutions of #4–#7.

## Principles

- **Scope.** Every settled rule has at least one automated case. The three headline races (competing Holds, expiry during checkout, repeated payment confirmation) additionally get concurrent tests with boundary timing and a place in the browser demo.
- **Real database.** Cases run against PostgreSQL through Testcontainers (see [tech-stack.md](tech-stack.md)). Each test class starts from a freshly seeded schema: a new container, or truncate and re-seed.
- **Two assertions per case.** Each case checks the API response and queries PostgreSQL directly. After every race case the shared invariants below also run, to catch what a response does not show.
- **One clock.** The application uses a single injectable `java.time.Clock` as its only time source. Deadlines are stored as timestamps and compared against it. Tests set the Clock explicitly and never use `Thread.sleep` to wait for expiry.
- **Time of processing.** A deadline is judged by reading the Clock after the Order's row lock (and the related ShowSeat locks) has been acquired, never before waiting for the lock. This matches "the first to lock wins" in #6.
- **Concurrent harness.** Race cases use a start barrier (`CountDownLatch` or `CyclicBarrier`), 10 threads and 20 repetitions on freshly seeded data. Assertions are about outcomes and invariants, never about which thread ran first.
- **Extra Customers.** The runtime seed contains exactly two Customers (besides two Organizers and an Admin, who never book). Test fixtures create as many additional Customers as a case needs, because each Customer may have only one active Hold.

## Headline races

### Competing Holds

| ID | Case | Expected |
|---|---|---|
| C-01 | 10 Customers race for the same single ShowSeat | Exactly one Hold is created. The other nine receive a conflict naming that ShowSeat. |
| C-02 | Overlapping selections A1–A3 and A3–A5 are requested at the same time | Exactly one Hold is created. The losing request reserves none of its seats (all-or-nothing). |
| C-03 | Two requests for the same two seats in opposite order (A1,A2 and A2,A1) | No deadlock. Exactly one request wins. |
| C-04 | A replacement races a new acquisition for a seat the replacement releases | Every ShowSeat has at most one owner afterwards. The replacement is all-or-nothing. |
| C-05 | Two tabs of the same Customer send the same acquisition request (retry) | One Hold. Both responses return the same Hold and the same deadline. |

### Expiry during checkout

| ID | Case | Expected |
|---|---|---|
| E-01 | The Hold expires before checkout | Checkout is rejected and no Order is created. |
| E-02 | The deadline passes between creating a Payment Attempt and a success confirmation | The confirmation is rejected. The Order is Expired, no Ticket is issued, no ShowSeat is Sold. |
| E-03 | As E-02, but another Customer acquired the seats right at the deadline | The late success is rejected. The other Customer's Hold is intact and the seats are not Sold. |
| E-04 | Boundary: the Clock is 1 ms before the deadline, then exactly at it | 1 ms before: the confirmation succeeds. Exactly at the deadline: it is rejected. |
| E-05 | A confirmation races the moment of expiry | Row lock serialises them. The outcome is either Paid with its Tickets or Expired with none, never a mixture. |
| E-06 | A failure confirmation arrives after the deadline | Rejected like a success. The Order stays Expired. |
| E-07 | Checkout is retried after the deadline | Returns the existing Order as Expired. |

### Repeated confirmation

| ID | Case | Expected |
|---|---|---|
| R-01 | The same outcome is confirmed again sequentially | The response is indistinguishable from the first, apart from the Order's server time, which is always the time of the response (like the `Date` header). There is exactly one Ticket per ShowSeat. |
| R-02 | 10 threads confirm the same attempt at once | Exactly one Ticket per ShowSeat. The unique constraint is never violated. |
| R-03 | A different outcome is sent for an already recorded attempt | A conflict that returns the recorded result and changes nothing. |
| R-04 | A repeat arrives after the deadline for an attempt that already succeeded | Still Paid. The deadline is not re-checked. |
| R-05 | A fault is injected in the middle of the successful-confirmation transaction (for example while issuing Tickets) | Nothing is committed: Order Pending, ShowSeats not Sold, Hold intact, attempt Open, no Ticket. |
| R-06 | A failure outcome, then a retry with success | After the failure the Order is still Pending with its countdown. The retry then makes the Order Paid. |
| R-07 | A cancellation races a success confirmation | One wins. An Order is never both Cancelled and ticketed. |

## Cases for each remaining rule

| Area | IDs | Rules covered |
|---|---|---|
| Hold lifecycle (#4) | L-01 to L-06 | All-or-nothing acquisition; validation (empty, more than 6, duplicate, nonexistent, multiple Shows) preserves the existing Hold; one active Hold per Customer across Shows returns a conflict; replacement preserves the deadline and rejects a stale revision; repeated cancellation is harmless; expiry takes effect at the deadline without cleanup. |
| Checkout (#5) | K-01 to K-04 | Prices and total locked at Order creation; retrying checkout returns the same Order (one Order per Hold); cancelling a Pending Order releases its seats and closes any open attempt as Rejected; cancelling a Paid Order is rejected. |
| Access (#3) | A-01 to A-04 | Anonymous visitors can browse but are blocked from booking actions; another Customer's resource and an unknown ID return the same Not Found; logout invalidates the session's tokens immediately; refreshing or signing in again never extends a Hold deadline. |
| Ticket (#7) | T-01 to T-04 | One Ticket per Sold ShowSeat with a unique Ticket code; the internal lookup resolves a code to exactly one Valid Ticket for the right Show and seat; a past Show is labelled "Show has taken place" by moving the Clock while the Ticket stays Valid; "My tickets" returns only the owner's Tickets. |
| Sales Cutoff | S-01 to S-03 | A Hold requested exactly at the Show's start is rejected; replacing into a Show that has started is rejected and the old Hold is preserved; a Pending Order still pays after its Show has started. |
| Seed (#2, #39) | D-01 | Event 1 and Event 2 keep their four Shows' schedule and prices as in ADR 0001; six Events cover every Genre across Venues in Hà Nội and TP.HCM, one of them Draft; 460 ShowSeats; Premium and Standard rows as agreed; no overlapping Shows at a Venue; the database allows only the five Genres and Draft or Published. |
| Catalogue search (#39) | G-01 to G-05 | G-01: keyword (name or description, ignoring case), Genre, city and Venue-local date range, alone and combined, return exactly the matching Published Events with only their matching Shows; G-02: a Draft Event never appears, and its Shows answer Not Found and cannot be held, exactly like a nonexistent Show; G-03: an Event leaves the list when its last Show ends; G-04: results are paginated and malformed searches are rejected.; G-05: one Event (`GET /api/events/{eventId}`) is exactly as the list gives it for the same search, Shows narrowed alike, and answers Not Found for a Draft Event exactly like a nonexistent one, for an Event whose Shows have all ended and for one with no matching Show. |
| Order history (#40) | H-01 to H-04 | H-01: a Customer's history lists only their own Orders, in every status, newest first, each with its Event, Show and Venue, number of seats, total, status and when it was created, paid or cancelled, and anonymous requests are rejected; H-02: a Pending Order is listed as Expired from exactly its deadline without anything storing it; H-03: the status filter returns only Orders in that status, with Expired judged at the deadline; H-04: the history is paginated and malformed requests are rejected. The Order and Tickets screens it links to are owner-only (A-02). |
| Accounts (#41) | U-01 to U-04 | U-01: registration creates a Customer with its full name, signs them straight in with an ordinary Session, and they can hold seats at once and later sign in with the email in any case; U-02: an email already registered, whatever its case or surrounding spaces, answers 409, signs nobody in and changes nothing; U-03: invalid or missing fields answer 400 with an error for each field and create nothing, and a password needs at least 8 characters and at most 72 bytes; U-04: changing the password needs the current one and follows the registration rule, rejects the old password at the next sign-in, and at once rejects the access and refresh tokens of the Account's other Sessions while the Session it was changed from keeps working and other Accounts are untouched. The migrated seed accounts are Customers with full names. |
| Order Confirmation (#42) | M-01 to M-04 | M-01: a successful payment sends exactly one Order Confirmation, over real SMTP to the Customer's Account email, listing each seat with its Ticket reference and linking to "My tickets", never with a Ticket code; M-02: a repeated confirmation, and 10 concurrent ones (in R-02), queue and send no second email; M-03: a failed payment, a payment rejected after the deadline and a successful confirmation that rolls back send nothing, and the sender never reads a row that is not committed; M-04: a mail server that cannot be reached leaves the Order Paid, and the row is retried one, two, four and eight minutes later by the Clock, then marked Failed after five attempts and never sent again, while a retry after the server is back delivers it; an Order Confirmation that cannot be written counts as a failed attempt in the same way and never holds up the others. The background schedule sends without anything calling the sender. |
| Roles (#43, #44) | P-01 to P-03 | P-01: only Customers book: the seeded Organizers and Admin sign in with their Roles and get 403 from every Hold, Order, payment and Ticket endpoint, and nothing is held; P-02: Customers and the Admin get 403 from the Organizer endpoints and anonymous requests 401; P-03: Customers and Organizers get 403 from every Admin endpoint, anonymous requests 401, and nothing changes. |
| Organizer catalogue (#43) | O-01 to O-08 | O-01: an Organizer lists only its own Events, and another Organizer's Event, its revenue and its Shows answer exactly as unknown ones, for reads and changes alike, changing nothing; O-02: a new Event is a Draft that may lack its description and Genre, its details can be edited at any time, and a Published Event keeps its description and Genre; O-03: creating a Show at Venue-local times creates one available ShowSeat per Seat at the category prices, and the Organizer previews a Draft Event's seat map while the public gets Not Found; O-04: a Show overlapping another at the same Venue, starting in the past, ending before it starts, at an unknown Venue or without a positive price is rejected; O-05: a Show can be changed (prices, times, Venue) and removed before its first Hold, and is fixed from then on, also after that Hold is cancelled, expires or moves to another Show; O-06: publishing needs a name, description, Genre and a Show that has not started, judged by the Clock, and unpublishing hides the Event and blocks new Holds while an existing Hold still checks out and pays; O-07: an image upload accepts JPEG, PNG and WebP by their content up to exactly 5 MB, rejects any other type and anything larger, and the stored file is served back from the local store; O-08: Event Revenue counts only Paid Orders, per Show with tickets sold out of capacity, and names no Customer. |
| Audit Entries (#43) | W-01 to W-03 | W-01: each Organizer or Admin change writes exactly one Audit Entry with the actor, action, target, time and a summary; W-02: a change that fails, including one the database refuses, and a request that changes nothing write none; W-03: Audit Entries cannot be updated or deleted. |
| Admin tools (#44) | Z-01 to Z-05 | Z-01: the dashboard counts Orders in every status, a Pending Order as Expired from its deadline on, the revenue of Paid Orders only, tickets sold per Show out of capacity, Accounts by Role and Failed Order Confirmations; Z-02: an Admin creates an Organizer with a temporary password, which it signs in with and changes, and an email already taken in any case or invalid details are refused; Z-03: locking ends every Session of the Account at once, its access and refresh tokens alike, refuses sign-in with the right password (403) until it is unlocked, and an Admin cannot be locked or unlocked; Z-04: locking bars sign-in only: a locked Customer's Hold still expires at its deadline and a locked Organizer's Published Event can still be booked; Z-05: creating an Organizer, locking and unlocking each write one Audit Entry, a refused or repeated one none, and the Admin's audit list is newest first, paged and filtered by actor and action. |
| Payment Gateway (#58) | Y-01 | Y-01: with no gateway configured, Payment Attempts are paid through the mock gateway: the attempt's view names its gateway (`MOCK`) when it is started, read and settled, and the mock gateway takes its outcome from the browser. Only the gateway an attempt was started on may settle it, by the same rules whichever gateway it is; this is proved once a second gateway exists (#59). |

## Sales Cutoff

Decided here, as handed over from #7. No new Hold can be acquired for a Show once it has started, and a Hold cannot be replaced with a selection in a Show that has started; the start time itself is already closed. A Hold or Pending Order that exists keeps its own deadline and can still go through checkout and payment. The seat map shows a started Show as closed. Seed Show start times are offsets from the first startup, always in the future, and never overlap at one Venue. The glossary defines **Sales Cutoff**; no separate ADR.

## Where the cases are tested

Every case above has an automated test in `backend/src/test/java/com/ticketbooking`. Many test methods start with their case's ID (for example `c01_…`); the rest, such as those in `HoldLifecycleTest` and `CustomerAccessTest`, are named after the rule they prove.

| IDs | Test classes |
|---|---|
| C-01 to C-05 | `hold.HoldRaceTest` |
| E-01, E-07 | `order.CheckoutTest` |
| E-02 to E-04, E-06 | `payment.PaymentTest` |
| E-05 | `payment.PaymentRaceTest` |
| R-01, R-03 to R-06 | `payment.PaymentTest` |
| R-02, R-07 | `payment.PaymentRaceTest` |
| L-01 to L-03, L-05, L-06 | `hold.HoldLifecycleTest` |
| L-04 | `hold.HoldReplacementTest` |
| K-01 to K-03 | `order.CheckoutTest`; K-02 also `order.CheckoutRaceTest`, K-03 also `payment.PaymentTest` |
| K-04 | `payment.PaymentTest` |
| A-01, A-02 | `identity.CustomerAccessTest`; A-02 also in every owner-only resource's test, through `OwnershipIsolation` |
| A-03 | `identity.LogoutTest` |
| A-04 | `hold.HoldLifecycleTest` |
| T-01, T-02 | `ticket.TicketLookupTest` |
| T-03, T-04 | `ticket.MyTicketsTest` |
| S-01 to S-03 | `hold.SalesCutoffTest` |
| D-01 | `catalogue.CatalogueSeedTest` |
| H-01 to H-04 | `order.OrderHistoryTest` |
| U-01 to U-03 | `identity.RegistrationTest`; the migrated seed accounts in `identity.SignInTest` |
| U-04 | `identity.PasswordChangeTest` |
| M-01 to M-03 | `confirmation.OrderConfirmationTest`; M-02's concurrent case in `payment.PaymentRaceTest` (R-02); M-03's uncommitted row in `confirmation.OrderConfirmationDeliveryTest` |
| M-04 | `confirmation.OrderConfirmationDeliveryTest`; the schedule in `confirmation.OrderConfirmationScheduleTest` |
| G-01 to G-05 | `catalogue.CatalogueSearchTest`; G-05 `catalogue.CatalogueEventTest`; Draft Shows also `catalogue.CatalogueApiTest`, `hold.HoldLifecycleTest` and `hold.HoldReplacementTest` |
| P-01 to P-03 | `identity.RoleAccessTest` |
| O-01 | `catalogue.OrganizerOwnershipTest` |
| O-02, O-06 | `catalogue.PublishingTest` |
| O-03 to O-05 | `catalogue.OrganizerShowTest` |
| O-07 | `catalogue.EventImageTest` |
| O-08 | `catalogue.EventRevenueTest` |
| W-01 to W-03 | `catalogue.OrganizerAuditTest`; Admin changes in `admin.AdminAuditTest` (Z-05) |
| Z-01 | `admin.AdminDashboardTest` |
| Z-02 | `admin.OrganizerCreationTest` |
| Z-03, Z-04 | `admin.AccountLockingTest` |
| Z-05 | `admin.AdminAuditTest` |
| Y-01 | `payment.PaymentGatewayTest` |
| The `demo` profile | `hold.DemoProfileTest` (one minute); the default fifteen minutes in `hold.HoldLifecycleTest` |

Every concurrent case (C-01 to C-05, E-05, R-02, R-07 and K-02's races) runs through `Race`: 20 repetitions on freshly seeded data, 10 threads released by a start barrier, the SQL invariants after every repetition. The sequential headline cases (E-01 to E-04, E-06, E-07, R-01, R-03 to R-06) assert the invariants at their end.

## SQL invariants

Run after every race case. Implemented by `SqlInvariants` in the backend test support.

How the checks read the data: a Hold is an active reservation while it is not cancelled, its deadline is after the Clock's current time, and no Order has been created from it. A Pending Order is an active reservation while its deadline is after the Clock's current time. Once a Hold has been checked out, it and its Order count as one reservation. A Pending Order whose deadline has passed counts as Expired even if no process has updated its stored state yet. In invariant 1, a Sold ShowSeat also counts as owned, so an active reservation on a Sold ShowSeat is a violation.

1. A ShowSeat has at most one active reservation.
2. Every Sold ShowSeat has exactly one Ticket.
3. Every Ticket belongs to a Paid Order.
4. No Ticket exists, and no ShowSeat is Sold, for an Expired or Cancelled Order.
5. Ticket codes are unique.
6. No Customer has more than one active reservation.

## Browser demo

A manual script, with no end-to-end framework in the MVP. The step-by-step script, its SQL queries and the reset are in [demo.md](demo.md); this section is its outline. The browser app offers no outcome once an Order has expired and none after a payment has succeeded, so the script sends a late or repeated confirmation from Swagger UI in a tab of Customer 1's window. Use two browser windows signed in as the two seeded Customers (Customer 1 and Customer 2). Start with the `demo` profile, which shortens the Hold duration to one minute so expiry can be watched live. The default stays fifteen minutes and automated tests prove the real value through the Clock. All scenarios use Event 1 at Venue A (seeded as Hòa nhạc Mùa Thu at Sân khấu Tràng An). To reset the demo, run `docker compose down -v` and start again, which re-seeds all 460 ShowSeats and the demo accounts. Each step ends with SQL queries the person running the demo can use to confirm the database state.

1. **Competing Holds.** Customer 1 holds A1–A3. Customer 2 then holds A3–A5 and is rejected as a whole, told A3 is unavailable. A4 and A5 stay available.
2. **Expiry during checkout.** Customer 1 holds A1–A2, checks out and creates a Payment Attempt, then waits past the deadline. Customer 2 holds A1–A2 successfully. Customer 1 then chooses success and is rejected with the Order Expired, no Ticket, A1–A2 not Sold and Customer 2's Hold intact.
3. **Repeated confirmation.** Customer 1 holds B1–B2, checks out and pays successfully, then confirms again (resend or reload). The result is identical and there are still exactly 2 Tickets. Sending failure for the same attempt returns a conflict.
4. **Supporting scenarios** (use other seats so the three above are not consumed). A failed payment followed by a successful retry, and cancelling a Pending Order.
