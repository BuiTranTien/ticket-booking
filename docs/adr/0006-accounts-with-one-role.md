---
status: accepted
---

# Give every Account exactly one Role, and let only Customers book

Accepted on 2026-11-23 while planning the post-MVP roadmap (items 3–5 of [the roadmap](../roadmap.md)). Supersedes the scope boundary of [ADR 0002](0002-customer-access.md) that kept registration, organizers and admins out; its access, ownership and session rules still hold.

An Account has one Role: Customer, Organizer or Admin. Only Customers acquire Holds and own Orders and Tickets; Organizers and Admins who call booking endpoints get 403. We rejected multiple Roles per Account (an Organizer who also buys) and separate tables per kind of user: one Role keeps ADR 0002's rule that every Hold, Order and Ticket has exactly one Customer owner, without asking which "hat" an Account was wearing.

For the same reason a Role never changes. A Customer who already owns Orders could not become an Organizer without breaking that rule, so an Admin creates Organizer Accounts, with a temporary password, instead of promoting Customers. Every Account can change its own password, which ends its other Sessions; we rejected invitation emails with one-time set-password links as more machinery than the demo needs. Self-registration always creates a Customer, with no email verification or password recovery. Admins come only from the seed, and an Admin can lock any Account but another Admin: locking revokes all of its Sessions at once, while its Holds and Pending Orders expire normally and its Tickets stay valid. Locking only bars sign-in: a locked Organizer's Published Events stay on sale, and Admins do not take over or moderate Events.

In the schema, `customer` becomes `account` and `customer_session` becomes `account_session`; the `customer_id` columns on Holds, Orders and Tickets keep their name because their owner is a Customer.

Changes made by Organizers and Admins are recorded as Audit Entries in the same transaction as the change, and Audit Entries are never updated or deleted.
