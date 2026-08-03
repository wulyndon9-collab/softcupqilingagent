alter table audit_events add column sequence_no bigint;
alter table audit_events add column schema_version integer not null default 1;
alter table audit_events add column key_id varchar(128) not null default 'legacy-sha256';

update audit_events current_event
set sequence_no = (
    select count(*)
    from audit_events preceding_event
    where preceding_event.trace_id = current_event.trace_id
      and preceding_event.event_id <= current_event.event_id
);

alter table audit_events alter column sequence_no set not null;
alter table audit_events add constraint uq_audit_events_trace_sequence unique (trace_id, sequence_no);
alter table audit_events add constraint chk_audit_events_sequence check (sequence_no > 0);
alter table audit_events add constraint chk_audit_events_schema_version check (schema_version in (1, 2));
create index idx_audit_events_tenant_trace_sequence on audit_events(tenant_id, trace_id, sequence_no);
