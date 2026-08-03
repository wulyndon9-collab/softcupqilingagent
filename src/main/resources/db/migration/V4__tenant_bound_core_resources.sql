alter table approval_records add column tenant_id varchar(64) not null default 'default';
alter table execution_leases add column tenant_id varchar(64) not null default 'default';
alter table execution_records add column tenant_id varchar(64) not null default 'default';
alter table audit_traces add column tenant_id varchar(64) not null default 'default';
alter table audit_events add column tenant_id varchar(64) not null default 'default';

alter table execution_records drop constraint uq_execution_records_idempotency_key;
alter table execution_records add constraint uq_execution_records_tenant_idempotency unique (tenant_id, idempotency_key);

alter table approval_records add constraint chk_approval_tenant_id check (length(tenant_id) between 1 and 64);
alter table execution_leases add constraint chk_lease_tenant_id check (length(tenant_id) between 1 and 64);
alter table execution_records add constraint chk_execution_tenant_id check (length(tenant_id) between 1 and 64);

create index idx_approval_records_tenant_status_created
    on approval_records(tenant_id, status, created_at, approval_id);
create index idx_execution_leases_tenant_approval
    on execution_leases(tenant_id, approval_id);
create index idx_execution_records_tenant_status_created
    on execution_records(tenant_id, status, created_at, execution_id);
create index idx_audit_traces_tenant_started
    on audit_traces(tenant_id, started_at, trace_id);
