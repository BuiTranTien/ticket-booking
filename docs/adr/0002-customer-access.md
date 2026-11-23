---
status: accepted
---

# Require Customer ownership for booking actions

> The scope boundary on registration and roles is superseded by [ADR 0006](0006-accounts-with-one-role.md). The access, ownership and session rules still hold, for every Account.

Accepted on 2026-11-09 and confirmed by the user in [#3](https://github.com/BuiTranTien/ticket-booking/issues/3#issuecomment-6731078203). The local demo allows public discovery but requires a signed-in Customer for booking actions, with every hold, Order and ticket owned by that Customer. Two seeded email/password accounts keep account setup small while allowing the demo to prove isolation between Customers.

## Access and ownership

- Anonymous visitors may browse Events, Shows, prices, seat maps and availability.
- Authentication and server-side ownership checks are required to create, view or cancel holds; create or view Orders; perform or confirm mock payments; list tickets or open QR tickets.
- Derive Customer identity from the authenticated session, not a client-supplied Customer ID. Both demo accounts have equal privileges.
- Return the same Not Found response for nonexistent resources and resources owned by another Customer, without revealing ownership or contents.
- Preserve anonymous seat selection through sign-in, but acquire a hold only after server confirmation. If seats are unavailable, explain and require reselection.
- Switching accounts clears the previous account's displayed booking data and seat selection and loads the new account's data. Ownership never transfers.

## Session behavior

- Preserve the agreed Spring Security, JWT access/refresh tokens and BCrypt direction. Access tokens expire after 15 minutes. Refresh tokens have a fixed 7-day lifetime; refreshing does not extend that deadline.
- Preserve sign-in across page reloads and refresh automatically when possible. Failed or expired refresh requires sign-in again.
- Reauthentication never restarts or extends a hold deadline. The same Customer may resume only while their hold remains valid.
- Logout immediately ends the current browser session: revoke its refresh token and reject its existing access tokens through server-side session-status checks. Other sessions remain active.
- Clear private UI data on logout. Existing holds remain subject to normal expiry rather than being cancelled by logout.

Immediate logout deliberately requires server-side session state even though access tokens are JWTs. Token validity alone is insufficient to authorize a request after logout.

## Scope boundaries

Registration, password recovery, email verification, public ticket links and staff scanning are outside this MVP. QR tickets are opened in-app only by their owner. Hold lifecycle details belong to [#4](https://github.com/BuiTranTien/ticket-booking/issues/4); QR contents and validation meaning belong to [#7](https://github.com/BuiTranTien/ticket-booking/issues/7).
