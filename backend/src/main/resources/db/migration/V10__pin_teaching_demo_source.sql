-- Legacy activities keep their original plans and have no synthetic DEMO provenance.
alter table teaching_activity
    add column demo_task_id uuid,
    add column demo_final_snapshot_id uuid,
    add column standard_seg_version_id uuid,
    add constraint ck_activity_demo_complete check (
        num_nonnulls(demo_task_id, demo_final_snapshot_id, standard_seg_version_id) in (0, 3)),
    add constraint fk_activity_demo_snapshot foreign key (demo_final_snapshot_id, demo_task_id, standard_seg_version_id)
        references annotation_snapshot(id, task_id, seg_version_id),
    add constraint fk_activity_demo_scope foreign key (demo_task_id, scope_id)
        references annotation_task(id, scope_id),
    add constraint fk_activity_demo_guide foreign key (demo_task_id, guide_version_id)
        references annotation_task(id, guide_version_id);

create function check_teaching_demo_source() returns trigger language plpgsql as $$
begin
    if not exists(
        select 1 from annotation_task t join annotation_snapshot s on s.id=t.current_final_id
        where t.id=new.demo_task_id and t.kind='DEMO' and t.demo_state='PUBLISHED'
          and s.id=new.demo_final_snapshot_id and s.seg_version_id=new.standard_seg_version_id
          and s.source_kind='FINAL' and t.active_seg_id=s.seg_version_id
        for share of t
    ) then
        raise exception 'teaching source must pin the published final and active DEMO segmentation' using errcode='23514';
    end if;
    return new;
end $$;

create trigger activity_demo_source before insert on teaching_activity
    for each row when (new.demo_task_id is not null) execute function check_teaching_demo_source();

create trigger frozen_teaching_plan before update on teaching_activity for each row
    when (old.scope_id is distinct from new.scope_id
        or old.guide_version_id is distinct from new.guide_version_id
        or old.segment_plan is distinct from new.segment_plan
        or old.demo_task_id is distinct from new.demo_task_id
        or old.demo_final_snapshot_id is distinct from new.demo_final_snapshot_id
        or old.standard_seg_version_id is distinct from new.standard_seg_version_id)
    execute function reject_frozen_mutation();
