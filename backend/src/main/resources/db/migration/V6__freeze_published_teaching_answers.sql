-- Published versions are evidence for learner feedback. Add versions instead of editing their items.
create trigger frozen_published_answer before update or delete on answer_key_version
    for each row when (old.state in ('PUBLISHED', 'RETIRED')) execute function reject_frozen_mutation();

create trigger frozen_answer_item before update or delete on answer_item
    for each row execute function reject_frozen_mutation();

create function require_draft_answer_for_item() returns trigger language plpgsql as $$
begin
    perform 1 from answer_key_version where id = new.answer_key_id and state = 'DRAFT' for share;
    if not found then
        raise exception 'answer items require a draft answer version' using errcode = '23514';
    end if;
    return new;
end $$;

create trigger accept_draft_answer_item before insert on answer_item
    for each row execute function require_draft_answer_for_item();

create trigger frozen_training_feedback before update or delete on training_feedback
    for each row execute function reject_frozen_mutation();
