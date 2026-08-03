create table audit_anchor_outbox (
    tenant_id varchar(128) not null,
    trace_id varchar(64) not null,
    sequence_no bigint not null,
    root_hash varchar(128) not null,
    key_id varchar(128) not null,
    event_time timestamp with time zone not null,
    published_sequence_no bigint not null default 0,
    claimed_by varchar(256),
    claim_expires_at timestamp with time zone,
    attempt_count integer not null default 0,
    next_attempt_at timestamp with time zone not null,
    last_error_code varchar(64) not null default '',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    primary key (tenant_id, trace_id),
    constraint fk_audit_anchor_trace foreign key (trace_id) references audit_traces(trace_id) on delete cascade,
    constraint chk_audit_anchor_sequence check (sequence_no > 0),
    constraint chk_audit_anchor_published_sequence check (
        published_sequence_no >= 0 and published_sequence_no <= sequence_no
    ),
    constraint chk_audit_anchor_attempt_count check (attempt_count >= 0)
);

insert into audit_anchor_outbox (
    tenant_id, trace_id, sequence_no, root_hash, key_id, event_time,
    published_sequence_no, claimed_by, claim_expires_at, attempt_count,
    next_attempt_at, last_error_code, created_at, updated_at
)
select latest.tenant_id, latest.trace_id, latest.sequence_no, latest.event_hash, latest.key_id, latest.event_time,
       0, null, null, 0, current_timestamp, '', current_timestamp, current_timestamp
from audit_events latest
join (
    select trace_id, max(sequence_no) as maximum_sequence
    from audit_events
    group by trace_id
) heads on heads.trace_id = latest.trace_id and heads.maximum_sequence = latest.sequence_no;

create index idx_audit_anchor_pending
    on audit_anchor_outbox (published_sequence_no, sequence_no, next_attempt_at, updated_at);

create index idx_audit_anchor_claim_expiry
    on audit_anchor_outbox (claimed_by, claim_expires_at);
