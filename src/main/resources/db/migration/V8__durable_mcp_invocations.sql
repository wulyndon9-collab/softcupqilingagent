create table if not exists mcp_invocations (
    tenant_id varchar(128) not null,
    idempotency_key char(64) not null,
    session_ref char(64) not null,
    actor_id varchar(255) not null,
    tool_name varchar(128) not null,
    tool_version varchar(32) not null,
    canonical_arguments text not null,
    trace_id varchar(255) not null,
    approval_id varchar(255) not null default '',
    execution_id varchar(255) not null default '',
    status varchar(32) not null,
    result_json text not null default '{}',
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    primary key (tenant_id, idempotency_key),
    constraint chk_mcp_invocation_status check (
        status in ('RECEIVED', 'APPROVAL_REQUIRED', 'REJECTED', 'QUEUED', 'COMPLETED', 'FAILED')
    )
);

create index if not exists idx_mcp_invocations_actor_updated
    on mcp_invocations (tenant_id, actor_id, updated_at desc);

create index if not exists idx_mcp_invocations_execution
    on mcp_invocations (tenant_id, execution_id);

create index if not exists idx_mcp_invocations_trace
    on mcp_invocations (tenant_id, trace_id, updated_at desc);
