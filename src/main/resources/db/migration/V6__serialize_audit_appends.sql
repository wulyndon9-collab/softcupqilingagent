alter table audit_traces add column append_version bigint not null default 0;
alter table audit_traces add constraint chk_audit_traces_append_version check (append_version >= 0);
