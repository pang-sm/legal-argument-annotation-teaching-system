-- Keep V1 checksums stable for existing installations. Invalid legacy rows cause migration
-- to stop for explicit repair; never silently delete or reassign historical evidence.
alter table annotation_task add constraint uq_task_guide unique (id, guide_version_id);
alter table annotation_task add constraint uq_task_scope unique (id, scope_id);
alter table annotation_task add constraint uq_task_kind unique (id, kind);
alter table segmentation_version add constraint fk_seg_task_scope
    foreign key (task_id, scope_id) references annotation_task(id, scope_id);
alter table annotation_draft add constraint fk_draft_task_seg
    foreign key (seg_version_id, task_id) references segmentation_version(id, task_id);
alter table annotation_draft add constraint fk_draft_task_guide
    foreign key (task_id, guide_version_id) references annotation_task(id, guide_version_id);
alter table annotation_snapshot add constraint fk_snapshot_task_seg
    foreign key (seg_version_id, task_id) references segmentation_version(id, task_id);
alter table annotation_snapshot add constraint fk_snapshot_task_guide
    foreign key (task_id, guide_version_id) references annotation_task(id, guide_version_id);
alter table adjudication_draft add constraint fk_adjudication_task_seg
    foreign key (seg_version_id, task_id) references segmentation_version(id, task_id);
alter table adjudication_draft add constraint fk_adjudication_task_guide
    foreign key (task_id, guide_version_id) references annotation_task(id, guide_version_id);
alter table annotation_snapshot add constraint uq_snapshot_task_seg unique(id, task_id, seg_version_id);
alter table adjudication_decision add constraint uq_decision_task_seg unique(id, task_id, seg_version_id);
alter table adjudication_decision add constraint fk_previous_decision_context
    foreign key (previous_decision_id, task_id, seg_version_id)
    references adjudication_decision(id, task_id, seg_version_id);
alter table adjudication_decision add constraint fk_decision_source_context
    foreign key (source_snapshot_id, task_id, seg_version_id)
    references annotation_snapshot(id, task_id, seg_version_id);
alter table export_record add constraint fk_export_snapshot_context
    foreign key (snapshot_id, task_id) references annotation_snapshot(id, task_id);

-- Row locks in services serialize the workflows. A partial unique index also protects
-- concurrent SQL clients from assigning the same FORMAL user both independent roles.
alter table task_member add column task_kind varchar(16);
update task_member m set task_kind=t.kind from annotation_task t where t.id=m.task_id;
alter table task_member alter column task_kind set not null;
alter table task_member add constraint fk_member_task_kind
    foreign key(task_id, task_kind) references annotation_task(id, kind);
create function fill_member_task_kind() returns trigger language plpgsql as $$
begin
    select kind into new.task_kind from annotation_task where id=new.task_id;
    return new;
end $$;
create trigger member_task_kind before insert or update on task_member
    for each row execute function fill_member_task_kind();
create unique index uq_formal_independent_roles on task_member(task_id, user_id)
    where task_kind='FORMAL' and ended_at is null and member_kind in ('ANNOTATOR','ADJUDICATOR');

create function check_task_pointers() returns trigger language plpgsql as $$
begin
    if new.active_seg_id is not null and not exists (
        select 1 from segmentation_version s where s.id=new.active_seg_id and s.task_id=new.id
        and s.scope_id=new.scope_id and s.kind='UNIFIED' and s.state='CONFIRMED') then
        raise exception 'active segmentation must be a confirmed unified version of this task'
            using errcode='23514';
    end if;
    if new.current_final_id is not null and not exists (
        select 1 from annotation_snapshot s where s.id=new.current_final_id and s.task_id=new.id
        and s.source_kind='FINAL' and s.seg_version_id=new.active_seg_id
        and s.guide_version_id=new.guide_version_id) then
        raise exception 'current final must match the active task context' using errcode='23514';
    end if;
    return new;
end $$;
create constraint trigger task_pointer_context after insert or update on annotation_task
    deferrable initially deferred for each row execute function check_task_pointers();

create function check_segmentation_source() returns trigger language plpgsql as $$
begin
    if not exists(select 1 from segmentation_version u join segmentation_version p
        on p.task_id=u.task_id and p.scope_id=u.scope_id
        where u.id=new.unified_id and p.id=new.proposal_id and u.kind='UNIFIED'
        and u.state='CONFIRMED' and p.kind='PROPOSAL' and p.state='SUBMITTED') then
        raise exception 'unified source must be a submitted proposal in the same context' using errcode='23514';
    end if;
    return new;
end $$;
create trigger segmentation_source_context before insert or update on segmentation_source
    for each row execute function check_segmentation_source();

create function check_final_mapping() returns trigger language plpgsql as $$
begin
    if not exists(select 1 from annotation_snapshot s join adjudication_decision d
        on d.task_id=s.task_id and d.seg_version_id=s.seg_version_id
        where s.id=new.final_snapshot_id and d.id=new.decision_id and s.source_kind='FINAL') then
        raise exception 'final decision mapping must share task and segmentation' using errcode='23514';
    end if;
    return new;
end $$;
create trigger final_mapping_context before insert or update on final_snapshot_decision
    for each row execute function check_final_mapping();

-- Ordered append-only evidence must not depend on transaction start timestamps or random UUIDs.
-- V1 replay was ordered by created_at,id. Preserve that order for legacy rows;
-- assigning identities in heap scan order would silently change adjudications.
do $$
begin
    if exists(select 1 from version_validity
        group by object_kind, object_id, created_at having count(distinct state)>1) then
        raise exception 'ambiguous legacy validity order; review equal-time conflicting events before upgrading'
            using errcode='23514';
    end if;
end $$;
alter table adjudication_decision add column decision_order bigint generated always as identity;
alter table version_validity add column event_order bigint generated always as identity;
alter table adjudication_decision alter column decision_order set generated by default;
with legacy_order as (
    select id, row_number() over(order by created_at,id) as ordinal from adjudication_decision
)
update adjudication_decision d set decision_order=o.ordinal from legacy_order o where o.id=d.id;
alter table adjudication_decision alter column decision_order set generated always;
alter table version_validity alter column event_order set generated by default;
with legacy_order as (
    select id, row_number() over(order by created_at,id) as ordinal from version_validity
)
update version_validity v set event_order=o.ordinal from legacy_order o where o.id=v.id;
alter table version_validity alter column event_order set generated always;
-- Identity creation consumed N values; the next value remains N+1 after the permutation.
alter table adjudication_decision alter column created_at set default clock_timestamp();
alter table version_validity alter column created_at set default clock_timestamp();

create function reject_frozen_mutation() returns trigger language plpgsql as $$
begin
    raise exception 'frozen evidence is append-only' using errcode='23514';
end $$;
create trigger frozen_document_revision before update or delete on document_revision
    for each row execute function reject_frozen_mutation();
create trigger frozen_reason_scope before update or delete on reason_scope
    for each row execute function reject_frozen_mutation();
create trigger frozen_annotation_snapshot before update or delete on annotation_snapshot
    for each row execute function reject_frozen_mutation();
create trigger frozen_annotation_element before update or delete on element_annotation
    for each row execute function reject_frozen_mutation();
create trigger frozen_relation_expr before update or delete on relation_expr
    for each row execute function reject_frozen_mutation();
create trigger frozen_relation_argument before update or delete on relation_argument
    for each row execute function reject_frozen_mutation();
create trigger frozen_relation_root before update or delete on relation_root
    for each row execute function reject_frozen_mutation();
create trigger frozen_decision before update or delete on adjudication_decision
    for each row execute function reject_frozen_mutation();
create trigger frozen_validity_event before update or delete on version_validity
    for each row execute function reject_frozen_mutation();
create trigger frozen_training_snapshot before update or delete on training_snapshot
    for each row execute function reject_frozen_mutation();

-- Teaching answers and feedback may never cross activity/version boundaries.
alter table teaching_activity add constraint uq_activity_guide unique(id, guide_version_id);
alter table answer_key_version add constraint uq_answer_key_activity unique(id, activity_id);
alter table answer_key_version add constraint fk_answer_activity_guide
    foreign key(activity_id, guide_version_id) references teaching_activity(id, guide_version_id);
alter table teaching_activity add constraint fk_activity_answer_context
    foreign key(answer_key_id, id) references answer_key_version(id, activity_id)
    deferrable initially deferred;
create function check_training_answer_context() returns trigger language plpgsql as $$
begin
    if new.answer_key_id is not null and not exists(
        select 1 from training_attempt a join answer_key_version k on k.activity_id=a.activity_id
        where a.id=new.attempt_id and k.id=new.answer_key_id and k.state='PUBLISHED') then
        raise exception 'training answer must be published for the same activity' using errcode='23514';
    end if;
    return new;
end $$;
create trigger training_answer_context before insert or update on training_snapshot
    for each row execute function check_training_answer_context();
create function check_feedback_answer_context() returns trigger language plpgsql as $$
begin
    if not exists(select 1 from training_snapshot s join answer_item i on i.answer_key_id=s.answer_key_id
        where s.id=new.training_snapshot_id and i.id=new.answer_item_id) then
        raise exception 'feedback item must belong to the snapshot answer version' using errcode='23514';
    end if;
    return new;
end $$;
create trigger feedback_answer_context before insert or update on training_feedback
    for each row execute function check_feedback_answer_context();
