---
status: accepted
---

# Reject payment confirmation after the Order deadline

Accepted on 2026-11-15 for [#6](https://github.com/BuiTranTien/ticket-booking/issues/6). Any payment confirmation processed after the Pending Order's deadline, judged by server time when it is processed, is rejected whether it reports success or failure. The Order stays Expired, no Ticket is issued, and no ShowSeat becomes Sold, even if the seats are still unclaimed. Reviving an Order would contradict the rule that seats become available to others at the deadline.

A successful confirmation commits in one PostgreSQL transaction: the Payment Attempt result, the Order becoming Paid, its ShowSeats becoming Sold, the Hold being consumed and one Ticket per ShowSeat. A database-level unique constraint guarantees at most one Ticket per ShowSeat, so repeated or concurrent confirmations cannot issue a second one. A repeated confirmation returns the result already recorded for its attempt without re-checking the deadline.

Since [ADR 0010](0010-vnpay-sandbox-payment.md) the outcome comes from VNPay, and a rejected success is refunded in full.

See the [confirmed payment rules](https://github.com/BuiTranTien/ticket-booking/issues/6#issuecomment-6891236145) and the [checkout deadline decision](0004-checkout-deadline.md).
