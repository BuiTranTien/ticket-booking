-- Admin tools (ADR 0006, #44).
--
-- Creating an Organizer, locking and unlocking an Account write Audit Entries about that Account,
-- in the same transaction as the change.
alter table audit_entry
    drop constraint audit_entry_target_type_check,
    add constraint audit_entry_target_type_check check (target_type in ('EVENT', 'SHOW', 'ACCOUNT'));

-- The Admin's audit list: every entry newest first, or one action's.
create index audit_entry_created on audit_entry (created_at desc, id desc);
