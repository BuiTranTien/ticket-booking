# Ticket Booking

Shared domain language for discovering Shows and booking reserved seats.

## Language

### Accounts

**Account**:
A person's sign-in identity, identified by its email, with exactly one Role.
_Avoid_: User

**Role**:
What an Account may do: Customer, Organizer or Admin. An Account's Role is one of the three, never several.

**Customer**:
An Account with the Customer Role, the only Role that books. It owns its Holds, Orders and Tickets, and ownership remains with that Customer across Sessions. Self-registration always creates a Customer.

**Organizer**:
An Account with the Organizer Role, which owns the Events it creates and manages their Shows. An Organizer never books.

**Admin**:
An Account with the Admin Role, which oversees all Accounts and sales. An Admin never books.

**Locked Account**:
An Account an Admin has barred from signing in; locking ends all its Sessions at once. Its existing Holds and Pending Orders run to their deadlines, its Tickets stay valid, and a locked Organizer's Published Events stay on sale. Admins cannot be locked.

**Audit Entry**:
A permanent record of one change an Organizer or Admin made: who, what, to which Event, Show or Account, and when. Customers' actions are not audited.

**Session**:
An Account's sign-in on one browser, lasting a fixed seven days from signing in. Logging out ends that Session at once; the Account's other Sessions stay active. Changing the Account's password ends all its other Sessions. A Session proves who the Account is but owns nothing: Holds, Orders and Tickets belong to the Customer.

### Catalogue

**Event**:
Something presented through one or more Shows, owned by one Organizer and classified by one Genre. An Event is either Draft or Published.

**Genre**:
The kind of an Event: Concert, Theatre, Sports, Conference or Other.
_Avoid_: category (that word belongs to Seats: Standard / Premium)

**Draft Event**:
An Event visible only to its Organizer. No Hold can be acquired for its Shows.

**Published Event**:
An Event shown in the public catalogue whose Shows can be booked until their Sales Cutoff. Unpublishing returns it to Draft: it leaves the catalogue and no new Hold can be acquired, but existing Holds and Pending Orders keep their deadlines and Tickets stay valid.

**Past Event**:
An Event whose last Show has ended. It is not a stored state, and the catalogue no longer lists it.

**Show**:
A scheduled occurrence of an Event at a particular Venue, occupying that Venue from its start time until its end time. Shows at the same Venue never overlap. Its Organizer may change or remove it only until its first Hold; from then on it is fixed.

**Event Revenue**:
The sum of the totals of an Event's Paid Orders. Pending, Expired and Cancelled Orders never count.

**Venue**:
The location hosting a Show, in a city at a street address, with a layout of physical Seats and a time zone. A Show's times are local to its Venue and are always shown in the Venue's time zone, whatever the viewer's own.

**Seat**:
A physical seat within a Venue, identified by a seat label and category. The same Seat can be used in multiple Shows.

**ShowSeat**:
A seat for a particular Show, corresponding to one physical Seat at that Show's Venue. Its availability and price belong to that Show.

### Booking

**Hold**:
A Customer-owned temporary reservation of a group of ShowSeats for one Show, with a shared expiry deadline. Checking out a Hold turns it into a Pending Order; from then on the Hold is checked out for good and its reservation belongs to that Order.

**Sales Cutoff**:
The moment a Show starts. From then on no new Hold can be acquired for that Show, and no existing Hold can be replaced with a selection in a Show that has started. A Hold or Pending Order that already exists keeps its own deadline and can still proceed to checkout and payment.

**Pending Order**:
A Customer's Order awaiting payment, with a fixed selection of ShowSeats and agreed prices. Its seat reservation inherits the expiry deadline of the original Hold.

**Payment Gateway**:
The outside service that collects a Customer's money for a Payment Attempt and reports its outcome. The demo can instead use a mock gateway, where the Customer chooses the outcome and no money is collected.

**Payment Attempt**:
One try to pay a Pending Order's full agreed total, settled by the Payment Gateway's outcome of success or failure. A failed attempt leaves the Order pending; a Customer may try again until the Order's deadline.

**Refund**:
The return of the whole amount a Payment Gateway collected for a Payment Attempt that could not pay its Order, because the Order had expired, been cancelled or already been paid. It happens without the Customer asking.
_Avoid_: using it for giving back the money of a Paid Order, which never happens

**Paid Order**:
An Order whose payment succeeded before its deadline. Its ShowSeats are sold permanently, and it is final: it cannot be cancelled or Refunded.

**Expired Order**:
A Pending Order that reached its deadline without successful payment. A payment outcome arriving afterward is rejected and never revives the Order, even if its seats are still unclaimed; money collected for it is Refunded.

**Cancelled Order**:
A Pending Order the Customer cancelled before payment, releasing its ShowSeats immediately. A payment outcome arriving afterward is rejected, and money collected for it is Refunded.

**Sold**:
The final state of a ShowSeat bought through a Paid Order. A Sold ShowSeat never becomes available again.

**Ticket**:
Proof of purchase for one Sold ShowSeat, issued when its Order is paid. Each purchased ShowSeat has exactly one Ticket, shown to its owner as a QR code. The QR carries only a secret random Ticket code that identifies the Ticket and nothing else, and it never changes. A short Ticket reference is also shown for talking about the Ticket; it is not a credential and cannot replace the Ticket code. A Ticket is always valid, including after its Show has taken place: the demo has no check-in, no "used" state and no scanner, so the QR proves authenticity, not entry.

**Order Confirmation**:
The one email a Customer receives after their Order is paid, listing its Ticket references and pointing to "My tickets". It never carries a Ticket code, and it is sent only once the payment is permanent.

**Standard / Premium**:
The demo's two seat categories, assigned according to a Seat's position within its Venue.
