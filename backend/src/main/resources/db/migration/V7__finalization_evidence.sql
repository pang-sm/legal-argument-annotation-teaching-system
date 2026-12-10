create table finalization_evidence (
    snapshot_id uuid primary key,
    task_id uuid not null,
    finalized_by uuid not null references user_account(id),
    last_decision_order bigint not null,
    previous_snapshot_id uuid unique,
    reviews jsonb not null check (jsonb_typeof(reviews) = 'array'),
    foreign key (snapshot_id, task_id) references annotation_snapshot(id, task_id),
    foreign key (previous_snapshot_id, task_id) references annotation_snapshot(id, task_id),
    check (snapshot_id <> previous_snapshot_id)
);
create trigger frozen_finalization_evidence before update or delete on finalization_evidence
    for each row execute function reject_frozen_mutation();

-- A detailed JSON file includes the adjudicator's private decision history.
alter table export_record add column adjudicator_only boolean not null default false;
