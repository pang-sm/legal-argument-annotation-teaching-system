create table anonymous_registration_receipt (
    operation_id  uuid primary key,
    request_hash  char(64) not null,
    user_id       uuid not null references user_account (id),
    response_body jsonb not null,
    created_at    timestamptz not null default now()
);

-- Account administration must preserve at least one active administrator across accounts.
create table identity_administration_lock (
    singleton boolean primary key default true check (singleton)
);
insert into identity_administration_lock default values;

alter table role_application
    add column revision bigint not null default 0 check (revision >= 0),
    add column updated_at timestamptz not null default now();
update role_application
set revision = case when decided_at is null then 0 else 1 end,
    updated_at = coalesce(decided_at, created_at);

alter table guide_version
    add column revision bigint not null default 0 check (revision >= 0),
    add column relation_rules jsonb check (jsonb_typeof(relation_rules) = 'array');
alter table guide_version drop constraint ck_guide_state;
update guide_version
set state = case when state = 'RETIRED' then 'ARCHIVED' else state end,
    revision = case state when 'ACTIVE' then 1 else 2 end
where state <> 'DRAFT';
alter table guide_version
    add constraint ck_guide_state check (state in ('DRAFT', 'ACTIVE', 'ARCHIVED'));

create function protect_published_guide_version() returns trigger language plpgsql as $$
begin
    if old.state = 'ARCHIVED' or tg_op = 'DELETE'
        or new.state <> 'ARCHIVED' or new.revision <> old.revision + 1
        or row(new.version_code, new.source_file_id, new.source_hash, new.relation_rules,
               new.confirmed_by, new.effective_at, new.created_at)
           is distinct from
           row(old.version_code, old.source_file_id, old.source_hash, old.relation_rules,
               old.confirmed_by, old.effective_at, old.created_at) then
        raise exception 'Published guide versions are immutable' using errcode = '23514';
    end if;
    return new;
end;
$$;
create trigger protect_published_guide_version
    before update or delete on guide_version
    for each row when (old.state in ('ACTIVE', 'ARCHIVED'))
    execute function protect_published_guide_version();

create function protect_published_guide_content() returns trigger language plpgsql as $$
declare
    guide_state varchar(16);
begin
    if tg_op <> 'INSERT' then
        select state into guide_state from guide_version where id = old.guide_version_id for share;
        if guide_state <> 'DRAFT' then
            raise exception 'Published guide sections and labels are immutable' using errcode = '23514';
        end if;
    end if;
    if tg_op = 'DELETE' then
        return old;
    end if;
    select state into guide_state from guide_version where id = new.guide_version_id for share;
    if guide_state <> 'DRAFT' then
        raise exception 'Published guide sections and labels are immutable' using errcode = '23514';
    end if;
    return new;
end;
$$;
create trigger protect_published_guide_entry
    before insert or update or delete on guide_entry
    for each row execute function protect_published_guide_content();
create trigger protect_published_guide_label
    before insert or update or delete on label_definition
    for each row execute function protect_published_guide_content();
