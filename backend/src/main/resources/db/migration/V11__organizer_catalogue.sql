-- Organizer-managed catalogue (ADR 0006, ADR 0007, #43).
--
-- Every Event is owned by one Organizer, who alone sees and changes it. Databases seeded before
-- Organizers existed have Events but no Organizer to own them: those Events go to one placeholder
-- Organizer that cannot sign in (its password hash matches no password). Reset the demo data with
-- `docker compose down -v` to get the seeded Organizers instead.
alter table event
    add column organizer_id bigint references account (id);

insert into account (email, password_hash, role, full_name, created_at)
select 'former-seed-organizer@example.invalid', '', 'ORGANIZER', 'Former seed Organizer', now()
where exists (select 1 from event);

update event set organizer_id = (select id from account where email = 'former-seed-organizer@example.invalid');

alter table event
    alter column organizer_id set not null;

create index event_organizer on event (organizer_id);

-- A Draft may be saved before it is complete: it always has a name, but its description may be
-- empty and its Genre unset until it is published. A Published Event has all three (ADR 0007).
-- Events published before this migration (V7 gave them an empty description) are left as they are.
alter table event
    alter column genre drop not null,
    add constraint event_name_not_blank check (btrim(name) <> '');

alter table event
    add constraint event_published_is_complete
        check (status = 'DRAFT' or (genre is not null and btrim(description) <> '')) not valid;

-- An Organizer may change or remove a Show only until its first Hold (ADR 0007). first_held_at
-- records that moment for good, so the Show stays fixed after that Hold is cancelled, expires,
-- or moves its selection to another Show.
alter table show
    add column first_held_at timestamptz;

-- Existing Holds name only the Show they hold now. A Hold whose selection was ever replaced
-- (revision > 1) may have held other Shows first, which nothing records, so once one exists every
-- existing Show counts as held: better fixed than changed under a Customer.
update show s set first_held_at = now()
where exists (select 1 from hold h where h.show_id = s.id)
   or exists (select 1 from hold where revision > 1);

-- Audit Entries (ADR 0006): one permanent record per change an Organizer or Admin makes, written
-- in the same transaction as the change. They are only ever inserted.
create table audit_entry (
    id          bigint generated always as identity primary key,
    actor_id    bigint      not null references account (id),
    action      text        not null,
    target_type text        not null check (target_type in ('EVENT', 'SHOW')),
    target_id   bigint      not null,
    summary     text        not null,
    created_at  timestamptz not null
);

create index audit_entry_actor on audit_entry (actor_id, created_at desc);
create index audit_entry_action on audit_entry (action, created_at desc);

create function audit_entry_is_append_only() returns trigger
    language plpgsql as
$$
begin
    raise exception 'Audit Entries are never updated or deleted';
end;
$$;

create trigger audit_entry_append_only
    before update or delete on audit_entry
    for each statement execute function audit_entry_is_append_only();
