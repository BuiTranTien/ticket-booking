---
status: accepted
---

# Preserve the original deadline when replacing a Hold

Accepted on 2026-11-10 for [#4](https://github.com/BuiTranTien/ticket-booking/issues/4). A Customer has at most one active Hold across all Shows, with up to six ShowSeats and a five-minute deadline from successful acquisition. Replacing its selection, even across Shows, preserves that deadline so changing seats cannot extend the reservation window.

Replacement is atomic: reserve the entire new selection and release the old selection together, or preserve the original Hold if replacement fails. Changes must target the current Hold revision to prevent stale tabs from overwriting newer choices. Expiry is effective at the server-side deadline without waiting for cleanup.

Amended on 2026-12-03 by [ADR 0010](0010-vnpay-sandbox-payment.md): the deadline is fifteen minutes from acquisition, to leave time to pay on VNPay's page.

The full confirmed rules are recorded in the [resolution of #4](https://github.com/BuiTranTien/ticket-booking/issues/4#issuecomment-6772219661). Checkout handoff and deadline rules belong to #5; payment outcomes belong to #6.
