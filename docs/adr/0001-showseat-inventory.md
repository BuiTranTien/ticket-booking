---
status: accepted
---

# Establish ShowSeat inventory and prices when creating a Show

> Partly superseded by [ADR 0007](0007-organizer-managed-catalogue.md): Organizers may change a Show until its first Hold.
>
> On 2026-11-23 the seed was agreed to grow for catalogue search: Venues get realistic names in two cities (Hà Nội and TP.HCM), and about six Events cover every Genre, one of them Draft. Event 1, Event 2, their four Shows, prices and seat layouts below stay as they are; only display names change, and new Shows take free slots at the two Venues.

Accepted on 2026-11-05 and confirmed by the user in [#2](https://github.com/BuiTranTien/ticket-booking/issues/2#issuecomment-6661553910). Each Show owns separate ShowSeat inventory so the same physical Seat can have different availability and prices across Shows. Creating a Show creates one ShowSeat for every Seat in its Venue, initially available and sellable, with the Show's category price copied onto each ShowSeat.

For the demo, the Venue, seat layout, and ShowSeat prices are fixed after Show creation. This keeps the demo scope small and establishes complete inventory before customers browse or book a Show. Damaged seats, organizer-blocked seats, and sections closed for sale are outside the demo scope.

## Agreed seed data

- Two Events, each with one Show at Venue A and one at Venue B. Shows at the same Venue must not overlap.
- Venue A has 5 rows of 8 seats (40 Seats); Venue B has 6 rows of 10 seats (60 Seats). The four Shows have 200 ShowSeats in total.
- Rows use letters A, B, C, and so on; seat numbers start at 1 within each row. Seat labels such as A1 are unique within a Venue.
- The first two rows are Premium; all remaining rows are Standard. Each Seat's category is fixed within its Venue.
- Prices use VND, are stored as whole dong amounts, and must be greater than zero.

| Show | Standard (VND) | Premium (VND) |
|---|---:|---:|
| Event 1 — Venue A | 150,000 | 250,000 |
| Event 1 — Venue B | 180,000 | 300,000 |
| Event 2 — Venue A | 200,000 | 350,000 |
| Event 2 — Venue B | 220,000 | 400,000 |

## Decision boundaries

The hold lifecycle belongs to [#4](https://github.com/BuiTranTien/ticket-booking/issues/4). Checkout price capture belongs to [#5](https://github.com/BuiTranTien/ticket-booking/issues/5); assigning a price at ShowSeat creation does not settle that rule.
