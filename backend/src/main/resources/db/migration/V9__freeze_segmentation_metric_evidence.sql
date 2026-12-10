alter table metric_definition
    add column algorithm_code varchar(32),
    add column approval_evidence text,
    add column approved_by text,
    add column approved_on date,
    add constraint ck_metric_written_approval check (
        (approval_evidence is null and approved_by is null and approved_on is null)
        or (state = 'CONFIRMED' and confirmed_by is not null and confirmed_at is not null
            and nullif(btrim(approval_evidence), '') is not null
            and nullif(btrim(approved_by), '') is not null and approved_on is not null)
    );

-- Only bind the known executable algorithm. Historical approval metadata remains unverified.
update metric_definition set algorithm_code = 'BOUNDARY_JACCARD_V1'
where version_code = 'BOUNDARY_JACCARD_V1' and stage = 'SCOPING' and unit = 'segmentation_boundary';

create function protect_metric_definition() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'metric versions are append-only' using errcode = '23514';
    end if;
    if old.approval_evidence is not null or new.approval_evidence is null or new.state <> 'CONFIRMED'
       or row(new.id, new.stage, new.unit, new.formula, new.missing_policy, new.version_code,
              new.algorithm_code, new.created_at)
           is distinct from
          row(old.id, old.stage, old.unit, old.formula, old.missing_policy, old.version_code,
              old.algorithm_code, old.created_at) then
        raise exception 'only the first written approval can be recorded for a metric version' using errcode = '23514';
    end if;
    return new;
end $$;
create trigger frozen_metric_definition before update or delete on metric_definition
    for each row execute function protect_metric_definition();

alter table metric_record
    add column basis_seg_version_id uuid,
    add column detail jsonb,
    add column min_value numeric,
    add column pair_count integer,
    add constraint uq_metric_record_task unique (id, task_id),
    add constraint fk_metric_basis_task foreign key (basis_seg_version_id, task_id)
        references segmentation_version (id, task_id),
    add constraint ck_metric_pair_evidence check (
        (detail is null and min_value is null and pair_count is null and basis_seg_version_id is null)
        or (detail is not null and jsonb_typeof(detail) = 'array' and min_value is not null and pair_count is not null
            and min_value between 0 and 1 and pair_count > 0 and jsonb_array_length(detail) = pair_count)
    );
create trigger frozen_metric_record before update or delete on metric_record
    for each row execute function reject_frozen_mutation();

alter table segmentation_version
    add column confirmation_metric_id uuid,
    add constraint ck_seg_confirmation_metric check (confirmation_metric_id is null or kind = 'UNIFIED'),
    add constraint fk_seg_confirmation_metric_task foreign key (confirmation_metric_id, task_id)
        references metric_record (id, task_id);

create trigger frozen_seg_confirmation_metric before update of confirmation_metric_id on segmentation_version
    for each row when (old.confirmation_metric_id is distinct from new.confirmation_metric_id)
    execute function reject_frozen_mutation();
