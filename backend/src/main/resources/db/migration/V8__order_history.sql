-- Order history (#40): when an Order was paid or cancelled, and listing a Customer's Orders
-- newest first.
--
-- Expired is still never stored: a Pending Order is Expired from its deadline on, by the Clock,
-- and the moment it expired is its deadline.
alter table customer_order
    add column paid_at      timestamptz,
    add column cancelled_at timestamptz;

-- Orders paid before this migration were paid when their successful Payment Attempt settled.
update customer_order o
set paid_at = pa.settled_at
from payment_attempt pa
where pa.order_id = o.id and pa.status = 'SUCCEEDED' and o.status = 'PAID';

-- Every Paid Order records when it was paid. Orders cancelled before this migration have no
-- record of when, so cancelled_at stays empty for them; only a Cancelled Order has one.
alter table customer_order
    add constraint customer_order_paid_at_check check ((status = 'PAID') = (paid_at is not null)),
    add constraint customer_order_cancelled_at_check check (status = 'CANCELLED' or cancelled_at is null);

create index customer_order_customer_created on customer_order (customer_id, created_at);
