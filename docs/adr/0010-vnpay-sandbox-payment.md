---
status: accepted
---

# Pay through the VNPay sandbox, refunding payments that cannot pay their Order

Accepted on 2026-12-03 with the user. Payment Attempts are paid through the [VNPay PAY sandbox](https://sandbox.vnpayment.vn/apis/docs/thanh-toan-pay/pay.html) instead of only the mock gateway, so the outcome of a payment now comes from a party the Customer does not control. No real money moves: a real VNPay merchant contract and public deployment stay out of scope.

**The outcome comes only from VNPay.** Starting an attempt redirects the browser to a VNPay payment URL signed with HMAC-SHA512; each attempt is one VNPay transaction with its own reference, and the URL's expiry is the Order's deadline. VNPay's server-to-server IPN call settles the attempt, after its signature and amount are checked. The return URL only shows the browser what the server has recorded. Open attempts whose IPN never arrived are settled later by asking VNPay for the transaction's result (`querydr`). The secret key comes from the environment, never from the repository.

**Late or cancelled payments are refunded, not revived.** [ADR 0005](0005-reject-late-payment.md) stands: an outcome processed after the Order's deadline, or after it was cancelled, is rejected, judged by server time when the IPN is processed, even if the Customer paid in time and the IPN arrived late. When the rejected outcome is a success, VNPay has collected money no Ticket stands for, so the same transaction that rejects it queues a Refund of the full amount, unique per attempt. A background sender requests it from VNPay's refund API only after commit, retries a limited number of times as the Order Confirmation does ([ADR 0008](0008-order-confirmation-outbox.md)), then marks it Failed for handling on VNPay's merchant portal. A second success for an Order that is already Paid is refunded the same way.

**The Hold lasts fifteen minutes.** Checkout still keeps the Hold's deadline ([ADR 0004](0004-checkout-deadline.md)), and five minutes from seat selection left too little time to pay on VNPay's page, which would turn many payments into Refunds. This replaces the five minutes of [ADR 0003](0003-seat-hold-lifecycle.md); the `demo` profile keeps its one minute.

**The mock gateway stays, behind configuration.** Which gateway the application uses is chosen at startup. Tests and the browser demo keep the mock gateway, so they need neither the network nor a VNPay account; only the mock gateway accepts an outcome from the browser.

## Considered Options

- **Revive the Order when its seats are still free.** Fewer Refunds, but it contradicts ADR 0005's rule that seats are free for others from the deadline, and the outcome would depend on what other Customers did meanwhile.
- **Extend the deadline when payment starts.** Keeps short Holds for browsing, but reopens ADR 0004's single cutoff and lets checking out lengthen a reservation.
- **Refunds approved by an Admin, or handled only by hand.** Safer against a refund bug, but a Customer whose money was taken for nothing would wait on a person; the refund amount is always the whole collected amount, so there is nothing to judge.
- **payOS.** It takes real money from an individual, but has no sandbox and no refund API.

## Consequences

- VNPay must reach the IPN URL over HTTPS on the public internet: locally that needs a tunnel exposing only that path.
- A Paid Order is still final: a Customer cannot ask for a Refund. Refunds exist only for money that never paid an Order.
