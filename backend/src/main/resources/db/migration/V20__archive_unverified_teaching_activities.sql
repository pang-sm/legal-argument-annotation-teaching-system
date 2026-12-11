-- A preserved legacy snapshot or cut is not proof of a reviewed publication.
-- Leave every historical reference and payload in place and close only the write path.
update teaching_activity a
set state = 'CLOSED', revision = revision + 1, updated_at = now()
where a.state <> 'CLOSED' and not exists (
    select 1 from demo_publication p
    where p.snapshot_id = a.demo_final_snapshot_id and p.task_id = a.demo_task_id
      and p.seg_version_id = a.standard_seg_version_id and p.guide_version_id = a.guide_version_id
      and p.reviewed_at <= a.created_at
);

create function require_reviewed_teaching_activity() returns trigger language plpgsql as $$
begin
    if not exists (
        select 1 from demo_publication p
        where p.snapshot_id = new.demo_final_snapshot_id and p.task_id = new.demo_task_id
          and p.seg_version_id = new.standard_seg_version_id and p.guide_version_id = new.guide_version_id
    ) then
        raise exception 'open teaching activity requires a reviewed DEMO binding' using errcode = '23514';
    end if;
    return new;
end $$;

create trigger reviewed_teaching_activity before insert or update of state on teaching_activity
    for each row when (new.state = 'OPEN') execute function require_reviewed_teaching_activity();
