# Ticket Booking

Shared domain language for discovering Shows and booking reserved seats.

## Language

**Customer**:
A customer account that owns its holds, Orders and tickets. Ownership remains with that Customer across sign-in sessions.

**Session**:
A Customer's sign-in on one browser, lasting a fixed seven days from signing in. Logging out ends that Session at once; the Customer's other Sessions stay active. A Session proves who the Customer is but owns nothing: Holds, Orders and Tickets belong to the Customer.

**Event**:
An event that can be presented through multiple Shows.

**Show**:
A scheduled occurrence of an Event at a particular Venue, occupying that Venue from its start time until its end time. Shows at the same Venue never overlap.

**Venue**:
The location hosting a Show, with a layout of physical Seats and a time zone. A Show's times are local to its Venue and are always shown in the Venue's time zone, whatever the viewer's own.

**Seat**:
A physical seat within a Venue, identified by a seat label and category. The same Seat can be used in multiple Shows.

**ShowSeat**:
A seat for a particular Show, corresponding to one physical Seat at that Show's Venue. Its availability and price belong to that Show.

**Hold**:
A Customer-owned temporary reservation of a group of ShowSeats for one Show, with a shared expiry deadline. Checking out a Hold turns it into a Pending Order; from then on the Hold is checked out for good and its reservation belongs to that Order.

**Sales Cutoff**:
The moment a Show starts. From then on no new Hold can be acquired for that Show, and no existing Hold can be replaced with a selection in a Show that has started. A Hold or Pending Order that already exists keeps its own deadline and can still proceed to checkout and payment.

**Pending Order**:
A Customer's Order awaiting payment, with a fixed selection of ShowSeats and agreed prices. Its seat reservation inherits the expiry deadline of the original Hold.

**Payment Attempt**:
One try to pay a Pending Order's full agreed total, settled by a mock gateway outcome of success or failure. A failed attempt leaves the Order pending; a Customer may try again until the Order's deadline.

**Paid Order**:
An Order whose payment succeeded before its deadline. Its ShowSeats are sold permanently, and it is final: it cannot be cancelled or refunded in the demo.

**Expired Order**:
A Pending Order that reached its deadline without successful payment. A payment outcome arriving afterward is rejected and never revives the Order, even if its seats are still unclaimed.

**Cancelled Order**:
A Pending Order the Customer cancelled before payment, releasing its ShowSeats immediately. A payment outcome arriving afterward is rejected.

**Sold**:
The final state of a ShowSeat bought through a Paid Order. A Sold ShowSeat never becomes available again.

**Ticket**:
Proof of purchase for one Sold ShowSeat, issued when its Order is paid. Each purchased ShowSeat has exactly one Ticket, shown to its owner as a QR code. The QR carries only a secret random Ticket code that identifies the Ticket and nothing else, and it never changes. A short Ticket reference is also shown for talking about the Ticket; it is not a credential and cannot replace the Ticket code. A Ticket is always valid, including after its Show has taken place: the demo has no check-in, no "used" state and no scanner, so the QR proves authenticity, not entry.

**Standard / Premium**:
The demo's two seat categories, assigned according to a Seat's position within its Venue.
