-- Freeze exact source sets without assigning fictitious rounds to historical records.
-- Legacy ties cannot be reconstructed. Use the recorded timestamp and a stable tie-break
-- for backfill only, then allocate every newly written submission from the sequence.
alter table annotation_snapshot add column submission_order bigint;
create sequence annotation_submission_order owned by annotation_snapshot.submission_order;
alter table annotation_snapshot disable trigger frozen_annotation_snapshot;
with legacy as (
    select id, row_number() over (order by submitted_at, id) as seq
    from annotation_snapshot
)
update annotation_snapshot s set submission_order = l.seq from legacy l where s.id = l.id;
alter table annotation_snapshot enable trigger frozen_annotation_snapshot;
select setval('annotation_submission_order', coalesce(max(submission_order), 1), count(*) > 0)
from annotation_snapshot;
alter table annotation_snapshot alter column submission_order set default nextval('annotation_submission_order');
alter table annotation_snapshot alter column submission_order set not null;
alter table annotation_snapshot add unique (submission_order);
alter table annotation_snapshot add unique (id, task_id, seg_version_id, guide_version_id, source_kind);
alter table annotation_snapshot add unique (id, owner_id);
create index ix_latest_personal_submission on annotation_snapshot
    (task_id, seg_version_id, guide_version_id, owner_id, submission_order desc)
    where source_kind = 'PERSONAL';

create table comparison_round (
    id uuid primary key,
    task_id uuid not null,
    seg_version_id uuid not null,
    guide_version_id uuid not null,
    revision_no bigint not null check (revision_no > 0),
    submission_ceiling bigint not null check (submission_ceiling >= 0),
    state varchar(16) not null check (state in ('BUILDING', 'FROZEN', 'SUPERSEDED')),
    base_final_snapshot_id uuid,
    final_kind varchar(16) generated always as ('FINAL') stored,
    created_by uuid not null references user_account(id),
    created_at timestamptz not null default clock_timestamp(),
    unique (task_id, revision_no),
    unique (id, task_id, seg_version_id, guide_version_id),
    unique (id, task_id, seg_version_id),
    foreign key (seg_version_id, task_id) references segmentation_version(id, task_id),
    foreign key (task_id, guide_version_id) references annotation_task(id, guide_version_id),
    foreign key (base_final_snapshot_id, task_id, seg_version_id, guide_version_id, final_kind)
        references annotation_snapshot(id, task_id, seg_version_id, guide_version_id, source_kind)
);
create unique index uq_current_comparison_round on comparison_round(task_id) where state = 'FROZEN';

create table comparison_round_member (
    round_id uuid not null,
    task_id uuid not null,
    seg_version_id uuid not null,
    guide_version_id uuid not null,
    owner_id uuid not null,
    snapshot_id uuid not null,
    source_kind varchar(16) generated always as ('PERSONAL') stored,
    primary key (round_id, owner_id),
    unique (round_id, snapshot_id),
    foreign key (round_id, task_id, seg_version_id, guide_version_id)
        references comparison_round(id, task_id, seg_version_id, guide_version_id),
    foreign key (snapshot_id, owner_id) references annotation_snapshot(id, owner_id),
    foreign key (snapshot_id, task_id, seg_version_id, guide_version_id, source_kind)
        references annotation_snapshot(id, task_id, seg_version_id, guide_version_id, source_kind)
);
create index ix_comparison_source on comparison_round_member(snapshot_id);
create trigger frozen_comparison_member before update or delete on comparison_round_member
    for each row execute function reject_frozen_mutation();

create function validate_round_member_insert() returns trigger language plpgsql as $$
begin
    if not exists (select 1 from comparison_round where id = new.round_id and state = 'BUILDING' for share) then
        raise exception 'comparison membership is frozen' using errcode='23514';
    end if;
    return new;
end $$;
create trigger comparison_member_insert before insert on comparison_round_member
    for each row execute function validate_round_member_insert();

create function validate_comparison_state() returns trigger language plpgsql as $$
begin
    if tg_op = 'INSERT' then
        if new.state = 'BUILDING' then
            return new;
        end if;
    elsif (to_jsonb(old) - 'state' - 'final_kind') = (to_jsonb(new) - 'state' - 'final_kind') then
        if old.state = 'FROZEN' and new.state = 'SUPERSEDED' then
            return new;
        end if;
        if old.state = 'BUILDING' and new.state = 'FROZEN'
            and exists (select 1 from annotation_task where id = old.task_id
                        and kind = 'FORMAL' and active_seg_id = old.seg_version_id)
            and (select count(*) from comparison_round_member where round_id = old.id) >= 2 then
            return new;
        end if;
    end if;
    raise exception 'comparison round has invalid state or evidence' using errcode='23514';
end $$;
create trigger comparison_state_context before insert or update on comparison_round
    for each row execute function validate_comparison_state();
create trigger frozen_comparison_round before delete on comparison_round
    for each row execute function reject_frozen_mutation();

alter table adjudication_draft add column comparison_round_id uuid;
alter table adjudication_draft add foreign key (comparison_round_id, task_id, seg_version_id, guide_version_id)
    references comparison_round(id, task_id, seg_version_id, guide_version_id);
alter table adjudication_decision add column comparison_round_id uuid;
alter table adjudication_decision add foreign key (comparison_round_id, task_id, seg_version_id)
    references comparison_round(id, task_id, seg_version_id);
alter table adjudication_decision drop constraint ck_decision_action, drop constraint ck_decision_source;
alter table adjudication_decision add constraint ck_decision_action
    check (action in ('ADOPT', 'RELABEL', 'REVOKE', 'CONFIRM_GRAPH', 'EXCLUDE', 'KEEP_CURRENT'));
alter table adjudication_decision add constraint ck_decision_source check (
    (action = 'ADOPT' and source_snapshot_id is not null and source_item_id is not null)
    or (action = 'RELABEL' and decided_value is not null)
    or (action = 'REVOKE' and previous_decision_id is not null)
    or action = 'CONFIRM_GRAPH'
    or (action in ('EXCLUDE', 'KEEP_CURRENT') and comparison_round_id is not null
        and target_kind = 'RELATION' and source_snapshot_id is not null and source_item_id is not null
        and length(btrim(reason)) > 0 and (action <> 'KEEP_CURRENT' or decided_value is not null))
);

create table comparison_round_final (
    final_snapshot_id uuid primary key,
    round_id uuid not null,
    task_id uuid not null,
    seg_version_id uuid not null,
    guide_version_id uuid not null,
    source_kind varchar(16) generated always as ('FINAL') stored,
    foreign key (round_id, task_id, seg_version_id, guide_version_id)
        references comparison_round(id, task_id, seg_version_id, guide_version_id),
    foreign key (final_snapshot_id, task_id, seg_version_id, guide_version_id, source_kind)
        references annotation_snapshot(id, task_id, seg_version_id, guide_version_id, source_kind)
);
create index ix_comparison_round_final on comparison_round_final(round_id);
create trigger frozen_comparison_final before update or delete on comparison_round_final
    for each row execute function reject_frozen_mutation();

create function validate_round_decision() returns trigger language plpgsql as $$
begin
    if new.comparison_round_id is not null then
        if not exists (select 1 from comparison_round where id = new.comparison_round_id and state = 'FROZEN') then
            raise exception 'decision must use the current comparison round' using errcode='23514';
        end if;
        if new.action in ('ADOPT', 'EXCLUDE') and not exists (
            select 1 from comparison_round_member where round_id = new.comparison_round_id
            and snapshot_id = new.source_snapshot_id) then
            raise exception 'decision source must be frozen in this round' using errcode='23514';
        end if;
        if new.action = 'KEEP_CURRENT' and not exists (
            select 1 from comparison_round where id = new.comparison_round_id
            and base_final_snapshot_id = new.source_snapshot_id) then
            raise exception 'kept structure must come from the captured base final' using errcode='23514';
        end if;
        if new.action = 'REVOKE' and not exists (
            select 1 from adjudication_decision where id = new.previous_decision_id
            and comparison_round_id = new.comparison_round_id) then
            raise exception 'revoked decision must belong to this round' using errcode='23514';
        end if;
    end if;
    return new;
end $$;
create trigger round_decision_context before insert on adjudication_decision
    for each row execute function validate_round_decision();

create function check_final_mapping_round() returns trigger language plpgsql as $$
begin
    if (select comparison_round_id from adjudication_decision where id = new.decision_id)
       is distinct from (select round_id from comparison_round_final where final_snapshot_id = new.final_snapshot_id) then
        raise exception 'final mapping and decision must share the comparison round' using errcode='23514';
    end if;
    return new;
end $$;
create constraint trigger final_mapping_round_context after insert or update on final_snapshot_decision
    deferrable initially deferred for each row execute function check_final_mapping_round();

create function supersede_comparison_after_segmentation_change() returns trigger language plpgsql as $$
begin
    update comparison_round set state = 'SUPERSEDED'
        where task_id = new.id and state = 'FROZEN' and seg_version_id is distinct from new.active_seg_id;
    return new;
end $$;
create trigger comparison_segmentation_changed after update of active_seg_id on annotation_task
    for each row when (old.active_seg_id is distinct from new.active_seg_id)
    execute function supersede_comparison_after_segmentation_change();

-- Bind all evidence dependents, including historical rounds. An already historical
-- final can be marked STALE without changing its immutable payload.
create function final_has_invalid_comparison_dependencies(final_id uuid) returns boolean language sql stable as $$
    with recursive final_graph(snapshot_id) as (
        values (final_id)
        union
        select d.source_snapshot_id from final_graph g
        join final_snapshot_decision m on m.final_snapshot_id = g.snapshot_id
        join adjudication_decision d on d.id = m.decision_id and d.action = 'KEEP_CURRENT'
    ), sources(snapshot_id) as (
        select m.snapshot_id from final_graph g
        join comparison_round_final f on f.final_snapshot_id = g.snapshot_id
        join comparison_round_member m on m.round_id = f.round_id
        union
        -- For pre-round results only the recorded adoption links are evidence.
        select d.source_snapshot_id from final_graph g
        join final_snapshot_decision m on m.final_snapshot_id = g.snapshot_id
        join adjudication_decision d on d.id = m.decision_id and d.action = 'ADOPT'
    )
    select exists (
        select 1 from sources s where coalesce((select v.state from version_validity v
            where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = s.snapshot_id
            order by v.event_order desc limit 1), 'VALID') <> 'VALID'
    )
$$;

create function propagate_comparison_source_invalidation() returns trigger language plpgsql as $$
declare
    affected_task uuid;
    affected_final uuid;
begin
    select task_id into affected_task from annotation_snapshot
        where id = new.object_id and source_kind = 'PERSONAL';
    if not found then
        return new;
    end if;
    perform 1 from annotation_task where id = affected_task for update;
    for affected_final in
        with recursive affected(snapshot_id) as (
            (select f.final_snapshot_id from comparison_round_final f
            join comparison_round_member m on m.round_id = f.round_id
            where m.snapshot_id = new.object_id
            union
            select m.final_snapshot_id from adjudication_decision d
            join final_snapshot_decision m on m.decision_id = d.id
            where d.action = 'ADOPT' and d.source_snapshot_id = new.object_id)
            union
            select m.final_snapshot_id from affected a
            join adjudication_decision d on d.source_snapshot_id = a.snapshot_id and d.action = 'KEEP_CURRENT'
            join final_snapshot_decision m on m.decision_id = d.id
        )
        select a.snapshot_id from affected a
        where not exists (select 1 from version_validity v
            where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = a.snapshot_id
            and v.reason_code = 'COMPARISON_SOURCE_INVALID' and v.basis_id = new.object_id)
    loop
        insert into version_validity (id, object_kind, object_id, state, reason_code, basis_id, changed_by)
        values (gen_random_uuid(), 'ANNOTATION_SNAPSHOT', affected_final, 'STALE',
                'COMPARISON_SOURCE_INVALID', new.object_id, new.changed_by);
        update annotation_task set current_final_id = null, revision = revision + 1, updated_at = now()
        where id = affected_task and current_final_id = affected_final;
    end loop;
    return new;
end $$;
create trigger comparison_source_invalidated after insert on version_validity
    for each row when (new.object_kind = 'ANNOTATION_SNAPSHOT' and new.state <> 'VALID'
        and new.reason_code is distinct from 'SEGMENTATION_REPLACED')
    execute function propagate_comparison_source_invalidation();

alter table review_issue add column revision bigint not null default 0;
