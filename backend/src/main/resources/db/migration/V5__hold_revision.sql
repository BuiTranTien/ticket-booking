-- Hold revision (ADR 0003).
--
-- Replacing a Hold's selection increments its revision. Replacing or cancelling names the revision
-- it was made from, and a change from an older revision is rejected, so a stale tab or device can
-- never overwrite a newer choice. Cancelling leaves the revision as it is: a cancelled Hold never
-- changes again, so revision 1 also means the Hold still has the selection it was acquired with.
alter table hold
    add column revision integer not null default 1 check (revision >= 1);
