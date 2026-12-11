-- Every legacy learner/activity workspace is attempt 1. Keep its original revision
-- and snapshot IDs so in-flight retries and old feedback links remain stable.
alter table training_attempt drop constraint uq_attempt;
alter table training_attempt
    add column attempt_no integer not null default 1 check (attempt_no > 0),
    add constraint uq_training_attempt_number unique (activity_id, learner_id, attempt_no);
alter table activity_member add constraint uq_teaching_member_context unique (id, activity_id, learner_id);
alter table teaching_activity
    add constraint uq_teaching_activity_basis unique (id, standard_seg_version_id, guide_version_id);
alter table training_attempt
    add column member_id uuid,
    add column seg_version_id uuid,
    add column guide_version_id uuid;
update training_attempt a set member_id = (
        select m.id from activity_member m
        where m.activity_id = a.activity_id and m.learner_id = a.learner_id
          and m.joined_at <= a.created_at and (m.ended_at is null or a.created_at < m.ended_at)
        order by m.joined_at desc, m.id limit 1
    ), seg_version_id = t.standard_seg_version_id, guide_version_id = t.guide_version_id
from teaching_activity t where t.id = a.activity_id;
alter table training_attempt
    alter column guide_version_id set not null,
    add constraint fk_training_member foreign key (member_id, activity_id, learner_id)
        references activity_member(id, activity_id, learner_id),
    add constraint fk_training_activity_basis foreign key (activity_id, seg_version_id, guide_version_id)
        references teaching_activity(id, standard_seg_version_id, guide_version_id),
    add constraint fk_training_activity_guide foreign key (activity_id, guide_version_id)
        references teaching_activity(id, guide_version_id);

create function fix_training_attempt_basis() returns trigger language plpgsql as $$
begin
    select standard_seg_version_id, guide_version_id into new.seg_version_id, new.guide_version_id
      from teaching_activity where id = new.activity_id;
    select id into new.member_id from activity_member where activity_id = new.activity_id
      and learner_id = new.learner_id and ended_at is null;
    if new.seg_version_id is not null and new.member_id is null then
        raise exception 'training attempts require eligible activity membership' using errcode='23514';
    end if;
    return new;
end $$;
create trigger training_attempt_basis before insert on training_attempt
    for each row execute function fix_training_attempt_basis();

create function check_training_attempt_basis_immutable() returns trigger language plpgsql as $$
begin
    if (new.id, new.activity_id, new.learner_id, new.member_id, new.seg_version_id, new.guide_version_id, new.attempt_no)
       is distinct from
       (old.id, old.activity_id, old.learner_id, old.member_id, old.seg_version_id, old.guide_version_id, old.attempt_no) then
        raise exception 'the attempt identity and its teaching basis are immutable' using errcode='23514';
    end if;
    return new;
end $$;
create trigger frozen_training_attempt_basis before update on training_attempt
    for each row execute function check_training_attempt_basis_immutable();

-- The published pointer is distinct from saved drafts, including older activities.
alter table answer_key_version add constraint uq_answer_key_activity_state unique (id, activity_id, state);
update teaching_activity t set answer_key_id = null where exists (
    select 1 from answer_key_version a where a.id = t.answer_key_id and a.state <> 'PUBLISHED');
set constraints all immediate;
alter table teaching_activity
    add column current_answer_state varchar(16) generated always as ('PUBLISHED') stored,
    add constraint fk_teaching_published_answer foreign key (answer_key_id, id, current_answer_state)
        references answer_key_version(id, activity_id, state);

create unique index uq_training_attempt_open_draft on training_attempt(activity_id, learner_id)
    where state = 'DRAFT';
create index ix_training_snapshot_attempt_history
    on training_snapshot(attempt_id, submitted_at desc, id);
create trigger frozen_training_attempt before update or delete on training_attempt
    for each row when (old.state = 'SUBMITTED') execute function reject_frozen_mutation();

-- Treat every pre-existing note as the original revision of its own issue.
alter table teaching_note
    add column issue_id uuid,
    add column version_no integer not null default 1 check (version_no > 0),
    add column previous_revision_id uuid,
    add column previous_version_no integer generated always as (version_no - 1) stored,
    add column revised_by uuid references user_account(id),
    add column revised_at timestamptz;
update teaching_note set issue_id = id, revised_by = created_by, revised_at = created_at;
alter table teaching_note
    alter column issue_id set not null,
    alter column revised_by set not null,
    alter column revised_at set not null,
    add constraint uq_teaching_note_issue_version unique (issue_id, version_no),
    add constraint uq_teaching_note_revision_context unique (id, issue_id, activity_id, note_kind, version_no),
    add constraint fk_teaching_note_previous_revision
        foreign key (previous_revision_id, issue_id, activity_id, note_kind, previous_version_no)
        references teaching_note(id, issue_id, activity_id, note_kind, version_no),
    add constraint ck_teaching_note_first_revision check (
        (version_no = 1 and issue_id = id and previous_revision_id is null)
        or (version_no > 1 and issue_id <> id and previous_revision_id is not null));
create index ix_teaching_note_activity_issue_version
    on teaching_note(activity_id, issue_id, version_no desc);
create trigger frozen_teaching_note before update or delete on teaching_note
    for each row execute function reject_frozen_mutation();
