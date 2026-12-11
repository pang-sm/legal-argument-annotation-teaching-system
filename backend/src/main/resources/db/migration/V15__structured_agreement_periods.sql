create table structured_metric_evidence (
    record_id uuid primary key,
    task_id uuid not null,
    definition_id uuid not null references metric_definition(id),
    round_id uuid not null,
    seg_version_id uuid not null,
    first_snapshot_id uuid not null,
    second_snapshot_id uuid not null,
    period_start date not null,
    period_end date not null,
    check (first_snapshot_id < second_snapshot_id and period_start <= period_end),
    foreign key (record_id, task_id) references metric_record(id, task_id),
    foreign key (round_id, task_id, seg_version_id) references comparison_round(id, task_id, seg_version_id),
    foreign key (round_id, first_snapshot_id) references comparison_round_member(round_id, snapshot_id),
    foreign key (round_id, second_snapshot_id) references comparison_round_member(round_id, snapshot_id),
    unique (round_id, definition_id, first_snapshot_id, second_snapshot_id, period_start, period_end)
);
create index ix_structured_metric_period on structured_metric_evidence (definition_id, period_start, period_end);
create index ix_structured_metric_task on structured_metric_evidence (task_id);
create trigger frozen_structured_metric_evidence before update or delete on structured_metric_evidence
    for each row execute function reject_frozen_mutation();

create function validate_structured_metric_evidence() returns trigger language plpgsql as $$
begin
    if not exists (
        select 1 from metric_record r
        join metric_definition d on d.id = r.definition_id
        join comparison_round c on c.id = new.round_id
        join annotation_snapshot a on a.id = new.first_snapshot_id
        join annotation_snapshot b on b.id = new.second_snapshot_id
        join segmentation_version s on s.id = new.seg_version_id
        join reason_scope scope on scope.id = s.scope_id
        where r.id = new.record_id and r.definition_id = new.definition_id
          and (d.stage, d.algorithm_code) in (('ELEMENT', 'ELEMENT_EXACT_V1'), ('RELATION', 'RELATION_ROOT_JACCARD_V1'))
          and d.state <> 'RETIRED' and r.confirmed = (d.approval_evidence is not null)
          and c.state = 'FROZEN' and r.basis_seg_version_id is null and r.scope_hash = scope.scope_hash
          and r.input_ids = jsonb_build_array(new.first_snapshot_id, new.second_snapshot_id)
          and (a.submitted_at at time zone 'UTC')::date between new.period_start and new.period_end
          and (b.submitted_at at time zone 'UTC')::date between new.period_start and new.period_end
          and r.numerator >= 0 and (
              (r.denominator > 0 and r.numerator <= r.denominator and r.value is not null)
              or (r.denominator is null and r.numerator = 0 and r.value is null)
          )
    ) then
        raise exception 'structured metric must match its frozen submissions, definition and period' using errcode = '23514';
    end if;
    return new;
end $$;

create trigger structured_metric_evidence_basis before insert on structured_metric_evidence
    for each row execute function validate_structured_metric_evidence();
