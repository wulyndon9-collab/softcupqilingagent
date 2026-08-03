create table execution_records (
    execution_id varchar(64) primary key,
    idempotency_key varchar(128) not null,
    lease_id varchar(64) not null,
    approval_id varchar(64) not null,
    trace_id varchar(64) not null,
    action_hash varchar(64) not null,
    tool_name varchar(128) not null,
    canonical_arguments text not null,
    idempotency varchar(32) not null,
    status varchar(32) not null,
    worker_id varchar(128) not null,
    lock_expires_at timestamp with time zone,
    heartbeat_at timestamp with time zone,
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    execution_success boolean,
    verified boolean,
    failure_code varchar(64) not null,
    verification_reason text not null,
    recovery_reason text not null,
    version bigint not null default 0,
    constraint fk_execution_records_lease foreign key (lease_id) references execution_leases(lease_id),
    constraint fk_execution_records_approval foreign key (approval_id) references approval_records(approval_id),
    constraint uq_execution_records_idempotency_key unique (idempotency_key),
    constraint uq_execution_records_lease unique (lease_id),
    constraint chk_execution_record_status check (status in (
        'PENDING', 'CLAIMED', 'RUNNING', 'SUCCEEDED', 'VERIFICATION_FAILED', 'FAILED', 'RECOVERY_REQUIRED', 'CANCELLED'
    )),
    constraint chk_execution_record_idempotency check (idempotency in ('SAFE_RETRY', 'IDEMPOTENT', 'NON_IDEMPOTENT')),
    constraint chk_execution_record_action_hash check (length(action_hash) = 64)
);

create index idx_execution_records_claim on execution_records(status, created_at, execution_id);
create index idx_execution_records_lock_expiry on execution_records(status, lock_expires_at);
create index idx_execution_records_trace on execution_records(trace_id, created_at);
