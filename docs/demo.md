# Browser demo

A manual script for the browser demo in [the verification cases](verification-cases.md#browser-demo). It reproduces the three headline races (competing Holds, expiry during checkout, repeated confirmation), a failed payment followed by a successful retry, and cancelling a Pending Order, with the Order Confirmation emails they send or do not send, in two browser windows signed in as the two seeded Customers. Every scenario ends with SQL queries that confirm the database state. Vocabulary follows [the glossary](../GLOSSARY.md).

The automated tests prove the same rules at exact timing boundaries; this script shows them to a person. It takes about 15 minutes.

## Start the demo

Requires Docker. From the repository root, start from fresh data, then start with the `demo` profile, which makes a Hold last **one minute** instead of fifteen so expiry can be watched live:

```bash
docker compose down -v
docker compose -f compose.yaml -f compose.demo.yaml up --build
```

The default `docker compose up --build` keeps the agreed fifteen minutes.

Open four things:

1. **Window 1**, a normal browser window: open http://localhost:8081, choose **Sign in**, and sign in as `customer1@example.com` / `customer1-password`.
2. **Window 2**, a private (incognito) window or another browser profile: open http://localhost:8081 and sign in as `customer2@example.com` / `customer2-password`. It must not share cookies with window 1: signing in as another Customer in a tab of the same window replaces the signed-in Customer in all its tabs.
3. **The API tab**, a second tab in window 1, for the two steps the browser app deliberately does not offer (confirming a payment after its deadline, and confirming one again). Open http://localhost:8081/api/docs/ui, expand `POST /api/auth/sign-in`, choose **Try it out**, send `{"email": "customer1@example.com", "password": "customer1-password"}`, copy `accessToken` from the response, choose **Authorize** at the top of the page, paste it and close the dialog. The token lasts 15 minutes; when a request returns 401, sign in and authorize again. This starts another Session for Customer 1, which does not affect window 1.
4. **Mailpit**, another tab: open http://localhost:8025. Every email the application sends arrives here instead of a real inbox; it starts empty. An Order Confirmation arrives within a few seconds of a successful payment, because a background sender delivers it from the outbox after the payment commits ([ADR 0008](adr/0008-order-confirmation-outbox.md)).

Open a terminal in the repository root for the SQL queries:

```bash
docker compose exec postgres psql -U ticket_booking -d ticket_booking
```

Every scenario uses **Event 1 at Venue A**: the Concert **Hòa nhạc Mùa Thu** at **Sân khấu Tràng An** in Hà Nội. On the home page, open the Event, then choose **Choose seats** on its Sân khấu Tràng An Show (the first of its two) to open the seat map; searching for `mùa thu` in the header or choosing the city Hà Nội narrows the list to find it quickly. Rows A and B are Premium (250,000 ₫), rows C to E Standard (150,000 ₫).

## Browse the catalogue

Optional, a minute before the scenarios. The home page features the Events on sale in a carousel under the Genres and lists the five Published Events, each with its image (the stand-up comedy night **Đêm hài độc thoại** has none and shows a placeholder with its Genre), description, first date and cities; the Draft Event **Nhạc Jazz dưới trăng** is never listed. Opening an Event lists its upcoming Shows. Type `KỊCH` in the header's search box and press Enter: only the Theatre Event is left, matched ignoring case. Choose the city TP.HCM, then open an Event: it lists only its Shows at Nhà hát Bến Nghé. Pick a date range: Shows are judged by their date at their Venue. **Clear filters** brings back the full list; the search stays in the URL, so the back button from a seat map returns to the same results.

## Queries

Paste these into `psql` when a step says so. Expiry happens at the deadline without any cleanup, so a stored `PENDING` Order or `ACTIVE` Hold may have expired: the queries judge that against `now()`, like the application.

**Q1. Reserved and sold seats** of Event 1 at Venue A (Hòa nhạc Mùa Thu at Sân khấu Tràng An). A seat that is not listed is available.

```sql
select label, status, held_by, pending_order_of, ticket
from (
    select st.row_label, st.seat_number, st.label, ss.status,
           (select c.email from hold h
              join hold_show_seat hs on hs.hold_id = h.id
              join customer c on c.id = h.customer_id
             where hs.show_seat_id = ss.id and h.status = 'ACTIVE' and h.deadline > now()
               and not exists (select 1 from customer_order o where o.hold_id = h.id)) as held_by,
           (select c.email from customer_order o
              join order_show_seat os on os.order_id = o.id
              join customer c on c.id = o.customer_id
             where os.show_seat_id = ss.id and o.status = 'PENDING' and o.deadline > now()) as pending_order_of,
           (select t.reference from ticket t where t.show_seat_id = ss.id) as ticket
    from show_seat ss
    join seat st on st.id = ss.seat_id
    join show sh on sh.id = ss.show_id
    join event e on e.id = sh.event_id
    join venue v on v.id = sh.venue_id
    where e.name = 'Hòa nhạc Mùa Thu' and v.name = 'Sân khấu Tràng An'
) seat
where status = 'SOLD' or held_by is not null or pending_order_of is not null
order by row_label, seat_number;
```

**Q2. Holds**, with the state the application sees.

```sql
select h.id, c.email,
       case when exists (select 1 from customer_order o where o.hold_id = h.id) then 'CHECKED_OUT'
            when h.status = 'CANCELLED' then 'CANCELLED'
            when h.deadline <= now() then 'EXPIRED'
            else 'ACTIVE' end as state,
       (select string_agg(st.label, ' ' order by st.row_label, st.seat_number)
          from hold_show_seat hs
          join show_seat ss on ss.id = hs.show_seat_id
          join seat st on st.id = ss.seat_id
         where hs.hold_id = h.id) as seats
from hold h
join customer c on c.id = h.customer_id
order by h.id;
```

**Q3. Orders**, with their Payment Attempts and Tickets.

```sql
select o.id, c.email,
       case when o.status = 'PENDING' and o.deadline <= now() then 'EXPIRED' else o.status end as state,
       o.total,
       (select string_agg(pa.id || ' ' || pa.status, ', ' order by pa.id)
          from payment_attempt pa where pa.order_id = o.id) as attempts,
       (select count(*) from ticket t where t.order_id = o.id) as tickets
from customer_order o
join customer c on c.id = o.customer_id
order by o.id;
```

**Q4. Invariants.** The six shared invariants from the verification cases. **No rows** means they all hold. The automated tests check the same invariants with `SqlInvariants` after every race case.

```sql
with active_reservation (reservation, customer_id, show_seat_id) as (
    select 'hold ' || h.id, h.customer_id, hs.show_seat_id
    from hold h join hold_show_seat hs on hs.hold_id = h.id
    where h.status = 'ACTIVE' and h.deadline > now()
      and not exists (select 1 from customer_order o where o.hold_id = h.id)
    union all
    select 'order ' || o.id, o.customer_id, os.show_seat_id
    from customer_order o join order_show_seat os on os.order_id = o.id
    where o.status = 'PENDING' and o.deadline > now()
), ended_order as (
    select id from customer_order
    where status in ('EXPIRED', 'CANCELLED') or (status = 'PENDING' and deadline <= now())
)
select '1. ShowSeat with more than one owner: ' || show_seat_id as violation
from (select show_seat_id from active_reservation
      union all select id from show_seat where status = 'SOLD') owner
group by show_seat_id having count(*) > 1
union all
select '2. Sold ShowSeat without exactly one Ticket: ' || ss.id
from show_seat ss
where ss.status = 'SOLD' and (select count(*) from ticket t where t.show_seat_id = ss.id) <> 1
union all
select '3. Ticket of an Order that is not Paid: ' || t.id
from ticket t join customer_order o on o.id = t.order_id
where o.status <> 'PAID'
union all
select '4. Ticket of an Expired or Cancelled Order: ' || t.id
from ticket t where t.order_id in (select id from ended_order)
union all
select distinct '4. Sold ShowSeat of an Expired or Cancelled Order: ' || ss.id
from show_seat ss join order_show_seat os on os.show_seat_id = ss.id
where ss.status = 'SOLD' and os.order_id in (select id from ended_order)
  and not exists (select 1 from order_show_seat paid_os
                  join customer_order paid on paid.id = paid_os.order_id
                  where paid_os.show_seat_id = ss.id and paid.status = 'PAID')
union all
select '5. Ticket code shared by Tickets ' || string_agg(id::text, ', ' order by id)
from ticket group by code having count(*) > 1
union all
select '6. Customer with more than one active reservation: ' || customer_id
from active_reservation
group by customer_id having count(distinct reservation) > 1;
```

**Q5. Order Confirmations**, the outbox rows the background sender delivers. `SENT` was delivered to Mailpit; `PENDING` is waiting for its first send or a retry at `next_attempt_at`; `FAILED` gave up after five attempts.

```sql
select oc.order_id, a.email, oc.status, oc.attempts, oc.next_attempt_at, oc.sent_at, oc.last_error
from order_confirmation_outbox oc
join customer_order o on o.id = oc.order_id
join account a on a.id = o.customer_id
order by oc.order_id;
```

## 1. Competing Holds

Two Customers want overlapping seats; the Hold is all or nothing (cases C-01, C-02).

1. Open the seat map of Event 1 at Venue A in **both** windows. Keep window 2's page as it is: the seat map does not refresh by itself, so it still shows A1–A3 as available after window 1 holds them, just as when two people choose at the same moment.
2. **Window 1**: select A1, A2 and A3 and choose **Hold these seats**. The Hold appears with a one-minute countdown.
3. **Window 2**: select A3, A4 and A5 and choose **Hold these seats**. It is rejected as a whole and names A3: "Some of these seats are no longer available: A3. Nothing was reserved; those seats were removed from your selection." A4 and A5 stay selected and still available: nothing was reserved for Customer 2.
4. Run the queries:
   - Q1: exactly A1, A2 and A3, each `AVAILABLE` with `held_by` `customer1@example.com`. A4 and A5 are not listed.
   - Q2: one `ACTIVE` Hold, Customer 1's, on `A1 A2 A3`. Customer 2 has no Hold.
   - Q4: no rows.
5. **Window 1**: choose **Cancel Hold**. The seats are released at once; Q1 returns no rows.

## 2. Expiry during checkout

A payment confirmed after the deadline is rejected even though the Customer started paying in time, and the seats someone else took at the deadline stay theirs (cases E-02, E-03).

1. **Window 1**: hold A1 and A2, choose **Check out**, then **Pay 500.000 ₫**. The mock payment gateway opens at `/payments/{attemptId}`: note the attempt number at the end of the address. Do not choose an outcome.
2. Wait until the countdown reaches zero, one minute after the Hold was acquired; checking out and starting to pay did not extend it. The gateway now says "Your Order expired at its deadline and its seats were released, so it can no longer be paid." and no longer offers an outcome.
3. **Window 2**: reload the seat map. A1 and A2 are available again: hold them.
4. **The API tab**: expand `POST /api/payment-attempts/{attemptId}/confirm`, choose **Try it out**, enter the attempt number and send `{"outcome": "SUCCESS"}`. The response is 409 with `reason` `PAYMENT_REJECTED`, the message "This Order expired at its deadline, so it can no longer be paid." and the Order `EXPIRED`.
5. Run the queries:
   - Q3: Customer 1's Order is `EXPIRED`, its attempt `REJECTED`, with 0 Tickets.
   - Q1: A1 and A2 are `AVAILABLE` (not Sold), with `held_by` `customer2@example.com`.
   - Q2: Customer 1's Hold is `CHECKED_OUT`; Customer 2's Hold on `A1 A2` is `ACTIVE`.
   - Q5: no row for the Expired Order.
   - Q4: no rows.
6. **Mailpit**: no email arrived; a rejected payment sends nothing.
7. **Window 2**: choose **Cancel Hold**.

## 3. Repeated confirmation

Confirming a payment again returns the recorded result and issues nothing new; the other outcome is a conflict that changes nothing (cases R-01, R-03).

1. **Window 1**: hold B1 and B2, check out and choose **Pay 500.000 ₫**. Note the attempt number, then choose **Payment succeeds**. The Tickets page lists two Tickets; note their references (such as `7K3M-Q9TD`).
2. Reload the page: the same two Tickets, nothing else.
3. **The API tab**: send `{"outcome": "SUCCESS"}` for that attempt. The response is 200 with the attempt `SUCCEEDED`, the Order `PAID` and the same two Tickets with the same references. Send it once more: the same again.
4. Send `{"outcome": "FAILURE"}` for the same attempt. The response is 409 with `reason` `OUTCOME_CONFLICT`, the message "This payment has already been recorded as succeeded." and the recorded result: the attempt still `SUCCEEDED`, the Order still `PAID`.
5. **Mailpit**: exactly one email, to `customer1@example.com`, "Your tickets for Hòa nhạc Mùa Thu". It names the Order, lists seats B1 and B2 with the Ticket references noted, and links to "My tickets" at http://localhost:8081/tickets. It carries no Ticket code: only "My tickets" shows the QR. The repeated confirmations sent no second email.
6. Run the queries:
   - Q3: the Order is `PAID` with one attempt, `SUCCEEDED`, and exactly 2 Tickets.
   - Q1: B1 and B2 are `SOLD`, each with its Ticket reference as noted.
   - Q5: one row for the Order, `SENT` after 1 attempt.
   - Q4: no rows.

## 4. Supporting scenarios

They use other seats, so the seats of the scenarios above are not consumed.

### A failed payment, then a successful retry

A failure settles only that attempt: the Order stays Pending until the same deadline and can be paid by a new attempt (case R-06). Do this within the minute.

1. **Window 2**: hold C1 and C2, check out and choose **Pay 300.000 ₫**, then **Payment fails**. The gateway says the payment failed, nothing was charged and the seats stay reserved until the same deadline; the countdown keeps running from where it was.
2. Choose **Try again**, then **Payment succeeds**. The Tickets page lists two Tickets.
3. Run the queries:
   - Q3: Customer 2's Order is `PAID` with two attempts, the first `FAILED` and the second `SUCCEEDED`, and 2 Tickets.
   - Q1: C1 and C2 are `SOLD` with their Ticket references.
   - Q5: one `SENT` row for the Order: the failed attempt queued nothing.
   - Q4: no rows.
4. **Mailpit**: one Order Confirmation to `customer2@example.com` listing C1 and C2.

### Cancelling a Pending Order

Cancelling releases the seats at once and rejects the payment still open for it (case K-03).

1. **Window 1**: hold D1 and D2, check out, choose **Pay 300.000 ₫** and note the attempt number. Go back to the Order with the **Your Order** link at the top of the gateway and choose **Cancel Order**. The Order is Cancelled.
2. **Window 2**: reload the seat map. D1 and D2 are available at once, without waiting for the deadline.
3. **The API tab**: send `{"outcome": "SUCCESS"}` for that attempt. The response is 409 `PAYMENT_REJECTED` with the Order `CANCELLED`.
4. Run the queries:
   - Q3: Customer 1's newest Order is `CANCELLED`, its attempt `REJECTED`, with 0 Tickets.
   - Q1: D1 and D2 are not listed.
   - Q4: no rows.

## Reset

Recreating the database volume re-seeds everything: all 460 ShowSeats of the nine Shows available, the demo accounts (both Customers, both Organizers and the Admin), no uploaded Event images, and no Holds, Orders or Tickets. Mailpit keeps its emails only until its container stops, so the same commands empty it too.

```bash
docker compose down -v
docker compose -f compose.yaml -f compose.demo.yaml up --build
```

Sign in again in both windows afterwards: the Sessions were deleted with the data. To confirm the reset in `psql`:

```sql
select count(*) as show_seats, count(*) filter (where status = 'AVAILABLE') as available from show_seat;
select email from customer order by email;
select (select count(*) from hold) as holds, (select count(*) from customer_order) as orders,
       (select count(*) from ticket) as tickets;
```

The first query returns 460 and 460, the second the two demo Customers, and the third zeros.
