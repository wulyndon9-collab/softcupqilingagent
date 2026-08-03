alter table approval_records add column version bigint not null default 0;
alter table approval_records add column updated_at timestamp with time zone not null default current_timestamp;

alter table approval_records add constraint chk_approval_status
    check (status in ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED', 'CONSUMED'));
alter table approval_records add constraint chk_approval_risk_level
    check (risk_level in ('SAFE', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL'));
alter table approval_records add constraint chk_approval_expiry
    check (expires_at > created_at);
alter table approval_records add constraint chk_approval_action_hash
    check (length(action_hash) = 64);

alter table execution_leases add constraint uq_execution_leases_approval unique (approval_id);
alter table execution_leases add constraint chk_execution_lease_expiry
    check (expires_at > issued_at);
alter table execution_leases add constraint chk_execution_lease_consumed_time
    check (consumed_at is null or consumed_at >= issued_at);
alter table execution_leases add constraint chk_execution_lease_action_hash
    check (length(action_hash) = 64);

create index idx_approval_records_status_expires_at on approval_records(status, expires_at);
create index idx_execution_leases_expires_at on execution_leases(expires_at);
