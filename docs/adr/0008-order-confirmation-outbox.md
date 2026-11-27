---
status: accepted
---

# Send the Order Confirmation through an outbox

Accepted on 2026-11-23 for roadmap item 6. The successful payment transaction of [ADR 0005](0005-reject-late-payment.md) also writes one outbox row for the Order, unique per Order. A background sender delivers outbox rows only after they are committed, makes at most five attempts in total (the first send and up to four retries, with growing delays), then marks the row Failed. Clarified on 2026-11-27 in [#42](https://github.com/BuiTranTien/ticket-booking/issues/42), whose acceptance criterion reads "marked Failed after five attempts". The Admin dashboard counts Failed Order Confirmations; there is no resend. Mail failures therefore never roll back a payment, and a repeated or concurrent confirmation cannot queue a second email.

We rejected sending from an after-commit listener (`@TransactionalEventListener(AFTER_COMMIT)`): it is simpler, but an email is lost for good if the application stops between the commit and the send. The outbox is also the shape the Kafka phase of the roadmap needs.

Locally and in the demo, mail goes to Mailpit in Docker Compose.
