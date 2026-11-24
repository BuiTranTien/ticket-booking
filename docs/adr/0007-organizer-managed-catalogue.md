---
status: accepted
---

# Let Organizers change a Show only until its first Hold

Accepted on 2026-11-23 for roadmap item 4. Partly supersedes [ADR 0001](0001-showseat-inventory.md): Shows were fixed from creation because only the seed created them. Creating a Show still creates one ShowSeat per Seat in its Venue with the category price copied onto each.

An Organizer may change a Show's times, Venue or category prices, or remove it, only while no Hold has ever been acquired for it. From the first Hold on, the Show is fixed: Customers may already be looking at, holding or paying for its ShowSeats, and changing them under them would need rules for re-pricing and moving bookings that the demo does not have. Changes must still keep Shows at one Venue from overlapping and start in the future. An Event's own details (name, description, Genre, image) may change at any time.

An Event is Draft or Published, nothing else. Publishing requires a name, description, Genre and at least one Show that has not started. Unpublishing is always allowed and only stops new Holds; existing Holds and Pending Orders keep their deadlines and Tickets stay valid. There is no cancelled state: cancelling an Event with Paid Orders would need refunds, and a Paid Order is final. "Past" is derived from the last Show's end time, never stored. Events are never deleted, so Audit Entries and Event Revenue always refer to an existing Event.

A Draft Event is visible only to its Organizer, who can preview its Shows' seat maps. The public catalogue and Show endpoints answer Not Found for a Draft Event's Shows, exactly as for a Show that does not exist. A Customer whose Hold or Pending Order is for a Show of an unpublished Event can still open it, check out and pay.
