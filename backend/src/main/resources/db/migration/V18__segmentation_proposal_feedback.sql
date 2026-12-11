drop index uq_seg_proposal_owner;
create unique index uq_seg_proposal_owner on segmentation_version(task_id, owner_id)
    where kind = 'PROPOSAL' and state = 'DRAFT';
create unique index uq_seg_proposal_successor on segmentation_version(parent_id)
    where kind = 'PROPOSAL' and parent_id is not null;

create table segmentation_proposal_feedback (
    proposal_id uuid primary key,
    task_id uuid not null,
    recorded_by uuid not null references user_account(id),
    note text not null check (char_length(btrim(note)) between 1 and 2000),
    recorded_at timestamptz not null default clock_timestamp(),
    foreign key (proposal_id, task_id) references segmentation_version(id, task_id)
);
create trigger frozen_segmentation_proposal_feedback before update or delete on segmentation_proposal_feedback
    for each row execute function reject_frozen_mutation();

create function verify_segmentation_proposal_revision() returns trigger language plpgsql as $$
begin
    if new.kind = 'PROPOSAL' and new.parent_id is not null and not exists (
        select 1 from segmentation_version p join segmentation_proposal_feedback f on f.proposal_id = p.id
        where p.id = new.parent_id and p.task_id = new.task_id and p.scope_id = new.scope_id
            and p.owner_id = new.owner_id and p.kind = 'PROPOSAL' and p.state = 'SUBMITTED'
    ) then
        raise exception 'proposal revision must follow returned submission by same owner' using errcode='23514';
    end if;
    return new;
end $$;
create trigger segmentation_proposal_revision_context before insert on segmentation_version
    for each row execute function verify_segmentation_proposal_revision();
