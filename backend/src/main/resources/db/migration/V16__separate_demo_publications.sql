alter table annotation_snapshot drop constraint ck_snapshot_kind, drop constraint ck_snapshot_owner;
alter table annotation_snapshot
    add constraint ck_snapshot_kind check (source_kind in ('PERSONAL', 'FINAL', 'DEMO')),
    add constraint ck_snapshot_owner check (source_kind = 'DEMO'
        or (source_kind = 'PERSONAL' and owner_id is not null)
        or (source_kind = 'FINAL' and owner_id is null));

alter table annotation_task
    add column demo_prepared_id uuid,
    add column demo_prepared_revision bigint,
    add column published_demo_id uuid,
    add column published_demo_kind varchar(16) generated always as ('DEMO') stored,
    add constraint fk_task_prepared_demo foreign key (demo_prepared_id, id, active_seg_id, guide_version_id, published_demo_kind)
        references annotation_snapshot(id, task_id, seg_version_id, guide_version_id, source_kind)
        deferrable initially deferred,
    add constraint fk_task_published_demo foreign key (published_demo_id, id, active_seg_id, guide_version_id, published_demo_kind)
        references annotation_snapshot(id, task_id, seg_version_id, guide_version_id, source_kind)
        deferrable initially deferred;

create table demo_publication (
    snapshot_id uuid primary key,
    task_id uuid not null,
    seg_version_id uuid not null,
    guide_version_id uuid not null,
    source_kind varchar(16) generated always as ('DEMO') stored,
    reviewed_by uuid not null references user_account(id),
    review_note text not null check (length(trim(review_note)) > 0),
    reviewed_at timestamptz not null default clock_timestamp(),
    legacy_audit_id uuid unique references audit_event(id),
    unique (snapshot_id, task_id, seg_version_id),
    foreign key (snapshot_id, task_id, seg_version_id, guide_version_id, source_kind)
        references annotation_snapshot(id, task_id, seg_version_id, guide_version_id, source_kind)
);

-- V12 recorded reviews at the task level. A dated approval can establish the
-- corresponding snapshot only when the available evidence identifies one current
-- candidate at that time. Ambiguous or undocumented states return to preparation.
create temporary table migration_demo_publication on commit drop as
select distinct on (candidate.id) candidate.id as snapshot_id, candidate.task_id,
       candidate.seg_version_id, candidate.guide_version_id, e.id as event_id,
       e.actor_id, e.occurred_at, e.summary ->> 'note' as review_note
from audit_event e
join annotation_task t on t.id = e.resource_id and t.kind = 'DEMO'
join lateral (
    select s.* from annotation_snapshot s
    where s.task_id = t.id and s.source_kind = 'FINAL' and s.submitted_at < e.occurred_at
    order by s.submitted_at desc, s.submission_order desc limit 1
) candidate on true
where e.action = 'DEMO_PUBLISHED' and e.resource_kind = 'ANNOTATION_TASK'
  and length(trim(e.summary ->> 'note')) > 0
  and exists (select 1 from task_member m where m.task_id = t.id and m.user_id = e.actor_id
      and m.member_kind = 'ADJUDICATOR' and m.assigned_at <= e.occurred_at
      and (m.ended_at is null or m.ended_at >= e.occurred_at))
  and not exists (select 1 from annotation_snapshot tied where tied.task_id = t.id and tied.source_kind = 'FINAL'
      and tied.id <> candidate.id and tied.submitted_at = candidate.submitted_at)
  and not exists (select 1 from comparison_round_final f where f.final_snapshot_id = candidate.id)
  and not exists (select 1 from version_validity invalid
      where invalid.object_kind = 'ANNOTATION_SNAPSHOT' and invalid.object_id = candidate.id
        and invalid.state <> 'VALID' and invalid.created_at <= e.occurred_at)
  and (candidate.id = t.current_final_id or exists (
      select 1 from teaching_activity a where a.demo_final_snapshot_id = candidate.id and a.created_at >= e.occurred_at))
order by candidate.id, e.occurred_at, e.id;

-- Update only the provenance classification. Snapshot IDs, payloads, all existing
-- foreign keys and validity histories are retained.
set constraints all immediate;
alter table annotation_snapshot disable trigger frozen_annotation_snapshot;
update annotation_snapshot s set source_kind = 'DEMO'
from migration_demo_publication proof where s.id = proof.snapshot_id;
alter table annotation_snapshot enable trigger frozen_annotation_snapshot;
insert into demo_publication(snapshot_id, task_id, seg_version_id, guide_version_id, reviewed_by,
                             review_note, reviewed_at, legacy_audit_id)
select snapshot_id, task_id, seg_version_id, guide_version_id, actor_id, review_note, occurred_at, event_id
from migration_demo_publication;

update annotation_task t set published_demo_id = p.snapshot_id, current_final_id = null
from demo_publication p
where t.kind = 'DEMO' and t.demo_state = 'PUBLISHED' and t.current_final_id = p.snapshot_id
  and t.active_seg_id = p.seg_version_id
  and coalesce((select v.state from version_validity v
      where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = p.snapshot_id
      order by v.event_order desc limit 1), 'VALID') = 'VALID';
update annotation_task set current_final_id = null, demo_state = 'PREPARING'
where kind = 'DEMO' and published_demo_id is null;

alter table annotation_task
    add constraint ck_task_final_formal check (current_final_id is null or kind = 'FORMAL'),
    add constraint ck_task_prepared_demo check (
        (demo_prepared_id is null and demo_prepared_revision is null)
        or (kind = 'DEMO' and active_seg_id is not null and num_nonnulls(demo_prepared_id, demo_prepared_revision) = 2)),
    add constraint ck_task_published_demo check (
        (demo_state is distinct from 'PUBLISHED' and published_demo_id is null)
        or (kind = 'DEMO' and demo_state = 'PUBLISHED' and active_seg_id is not null and published_demo_id is not null)),
    add constraint fk_task_demo_publication foreign key (published_demo_id, id, active_seg_id)
        references demo_publication(snapshot_id, task_id, seg_version_id) deferrable initially deferred;

create function check_snapshot_task_kind() returns trigger language plpgsql as $$
begin
    if not exists (select 1 from annotation_task t where t.id = new.task_id and
            ((t.kind = 'DEMO' and new.source_kind = 'DEMO')
              or (t.kind = 'FORMAL' and new.source_kind in ('FINAL','PERSONAL')))) then
        raise exception 'snapshot source kind must match task kind' using errcode='23514';
    end if;
    return new;
end $$;
create trigger snapshot_task_kind before insert on annotation_snapshot
    for each row execute function check_snapshot_task_kind();

create function check_demo_publication() returns trigger language plpgsql as $$
begin
    if not exists(select 1 from annotation_task t join annotation_snapshot s on s.id = t.demo_prepared_id
        where t.id = new.task_id and t.kind = 'DEMO' and t.demo_state = 'IN_REVIEW'
          and s.id = new.snapshot_id and s.source_kind = 'DEMO' and s.owner_id is null
          and t.active_seg_id = new.seg_version_id
          and coalesce((select v.state from version_validity v
              where v.object_kind = 'ANNOTATION_SNAPSHOT' and v.object_id = s.id
              order by v.event_order desc limit 1), 'VALID') = 'VALID'
          and exists(select 1 from task_member m where m.task_id = t.id and m.user_id = new.reviewed_by
              and m.member_kind = 'ADJUDICATOR' and m.ended_at is null)
        for update of t) then
        raise exception 'a prepared DEMO needs its assigned reviewer' using errcode='23514';
    end if;
    return new;
end $$;
create trigger demo_publication_review before insert on demo_publication
    for each row execute function check_demo_publication();
create trigger frozen_demo_publication before update or delete on demo_publication
    for each row execute function reject_frozen_mutation();

create or replace function check_final_mapping() returns trigger language plpgsql as $$
begin
    if not exists(select 1 from annotation_snapshot s join adjudication_decision d
        on d.task_id = s.task_id and d.seg_version_id = s.seg_version_id
        where s.id = new.final_snapshot_id and d.id = new.decision_id
          and s.owner_id is null and s.source_kind in ('FINAL','DEMO')) then
        raise exception 'final decision mapping must share task and segmentation' using errcode='23514';
    end if;
    return new;
end $$;

-- Unverified legacy activities retain their pinned cut and private attempts. They
-- do not make old snapshot contents eligible as a newly published class source.
alter table teaching_activity add constraint fk_teaching_reviewed_demo
    foreign key (demo_final_snapshot_id, demo_task_id, standard_seg_version_id)
    references demo_publication(snapshot_id, task_id, seg_version_id) not valid;
create or replace function check_teaching_demo_source() returns trigger language plpgsql as $$
begin
    if not exists(
        select 1 from annotation_task t join demo_publication p on p.snapshot_id = t.published_demo_id
        where t.id = new.demo_task_id and t.kind = 'DEMO' and t.demo_state = 'PUBLISHED'
          and p.snapshot_id = new.demo_final_snapshot_id and p.seg_version_id = new.standard_seg_version_id
          and p.seg_version_id = t.active_seg_id and p.guide_version_id = new.guide_version_id
        for share of t
    ) then
        raise exception 'teaching source must pin a published DEMO and its active segmentation' using errcode='23514';
    end if;
    return new;
end $$;
