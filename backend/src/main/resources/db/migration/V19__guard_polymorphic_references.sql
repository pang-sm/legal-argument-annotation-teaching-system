-- Validate new polymorphic references against fixed tables in the writer's transaction.
-- Earlier receipt shapes remain readable, including proposal submissions scoped as TASK.

create function validate_operation_receipt_reference() returns trigger language plpgsql as $$
declare
    creation_scope constant uuid := '00000000-0000-0000-0000-000000000000';
    valid boolean;
begin
    valid := case new.result_kind
        when 'USER_ACCOUNT' then exists (
            select 1 from user_account u where u.id = new.result_id and (
                (new.scope_kind = 'ACCOUNT_CREATE' and new.scope_id = creation_scope)
                or (new.scope_kind in ('ACCOUNT_STATUS', 'ACCOUNT_ROLES') and new.scope_id = u.id)))
        when 'ROLE_APPLICATION' then exists (
            select 1 from role_application a where a.id = new.result_id and (
                (new.scope_kind = 'ROLE_APPLY' and new.scope_id = creation_scope and a.user_id = new.actor_id)
                or (new.scope_kind = 'ROLE_DECISION' and new.scope_id = a.id and a.decided_by = new.actor_id)))
        when 'GUIDE_VERSION' then exists (
            select 1 from guide_version g where g.id = new.result_id and (
                (new.scope_kind = 'GUIDE_REGISTER' and new.scope_id = creation_scope)
                or (new.scope_kind = 'GUIDE_ACTIVATE' and new.scope_id = g.id)))
        when 'DOCUMENT_REVISION' then exists (
            select 1 from document_revision r join case_document d on d.id = r.document_id
            where r.id = new.result_id and d.created_by = new.actor_id and (
                (new.scope_kind = 'DOCUMENT_IMPORT' and new.scope_id = creation_scope)
                or (new.scope_kind = 'DOCUMENT_REVISE' and new.scope_id = d.id)))
        when 'REASON_SCOPE' then new.scope_kind = 'DOCUMENT_SCOPE' and exists (
            select 1 from reason_scope s join document_revision r on r.id = s.document_revision_id
            where s.id = new.result_id and r.document_id = new.scope_id and s.confirmed_by = new.actor_id)
        when 'TASK' then exists (
            select 1 from annotation_task t where t.id = new.result_id and (
                (new.scope_kind = 'TASK_CREATE' and new.scope_id = creation_scope and t.created_by = new.actor_id)
                or (new.scope_kind = 'TASK_MEMBERS' and new.scope_id = t.id)))
        when 'SEGMENTATION_PROPOSAL' then new.scope_kind in ('TASK', 'PROPOSAL_SUBMIT', 'PROPOSAL_REVISE') and exists (
            select 1 from segmentation_version s where s.id = new.result_id and s.task_id = new.scope_id
                and s.kind = 'PROPOSAL' and s.owner_id = new.actor_id)
        when 'PROPOSAL_FEEDBACK' then new.scope_kind = 'PROPOSAL_RETURN' and exists (
            select 1 from segmentation_proposal_feedback f where f.proposal_id = new.result_id
                and f.proposal_id = new.scope_id and f.recorded_by = new.actor_id)
        when 'UNIFIED_SEGMENTATION' then new.scope_kind = 'UNIFIED' and exists (
            select 1 from segmentation_version s where s.id = new.result_id and s.task_id = new.scope_id
                and s.kind = 'UNIFIED' and s.confirmed_by = new.actor_id)
        when 'ANNOTATION_SNAPSHOT' then exists (
            select 1 from annotation_snapshot s where s.id = new.result_id and s.task_id = new.scope_id and (
                (new.scope_kind = 'TASK' and (s.owner_id is null or s.owner_id = new.actor_id))
                or (new.scope_kind = 'DEMO_PUBLISH' and s.source_kind = 'DEMO')))
        when 'COMPARISON_ROUND' then new.scope_kind = 'TASK' and exists (
            select 1 from comparison_round r where r.id = new.result_id and r.task_id = new.scope_id and r.created_by = new.actor_id)
        when 'ADJUDICATION_DECISION' then new.scope_kind = 'TASK' and exists (
            select 1 from adjudication_decision d where d.id = new.result_id and d.task_id = new.scope_id and d.decided_by = new.actor_id)
        when 'REVIEW_ISSUE' then new.scope_kind = 'TASK' and exists (
            select 1 from review_issue r where r.id = new.result_id and r.task_id = new.scope_id)
        when 'ACTIVITY' then exists (
            select 1 from teaching_activity a where a.id = new.result_id and a.teacher_id = new.actor_id and (
                (new.scope_kind = 'ACTIVITY_CREATE' and new.scope_id = a.teacher_id)
                or (new.scope_kind in ('ACTIVITY_MEMBERS', 'ACTIVITY_CLOSE') and new.scope_id = a.id)))
        when 'ANSWER_KEY' then new.scope_kind in ('ANSWER_CREATE', 'ANSWER_PUBLISH') and exists (
            select 1 from answer_key_version k join teaching_activity a on a.id = k.activity_id
            where k.id = new.result_id and k.activity_id = new.scope_id and a.teacher_id = new.actor_id)
        when 'TRAINING_ATTEMPT' then new.scope_kind = 'TEACHING_RESTART' and exists (
            select 1 from training_attempt a where a.id = new.result_id and a.activity_id = new.scope_id and a.learner_id = new.actor_id)
        when 'TRAINING_SNAPSHOT' then new.scope_kind = 'TEACHING' and exists (
            select 1 from training_snapshot s join training_attempt a on a.id = s.attempt_id
            where s.id = new.result_id and a.activity_id = new.scope_id and a.learner_id = new.actor_id)
        when 'TEACHING_NOTE' then new.scope_kind = 'TEACHING_NOTE' and exists (
            select 1 from teaching_note n where n.id = new.result_id and n.activity_id = new.scope_id and n.created_by = new.actor_id)
        when 'EXPORT' then new.scope_kind = 'EXPORT' and exists (
            select 1 from export_record e where e.id = new.result_id and e.task_id = new.scope_id and e.requested_by = new.actor_id)
        else false
    end;
    if not valid then
        raise exception 'operation receipt reference does not match operation scope' using errcode = '23503';
    end if;
    return new;
end $$;

create constraint trigger operation_receipt_reference
    after insert or update of actor_id, scope_kind, scope_id, result_id, result_kind on operation_receipt
    deferrable initially deferred for each row execute function validate_operation_receipt_reference();

create function validate_audit_event_reference() returns trigger language plpgsql as $$
declare
    valid boolean;
begin
    valid := case new.resource_kind
        when 'TASK' then exists (
            select 1 from annotation_task t where t.id = new.resource_id
                and (not (new.summary ? 'roundId') or exists (
                    select 1 from comparison_round r where r.task_id = t.id and r.id::text = new.summary ->> 'roundId')))
        when 'ANNOTATION_TASK' then exists (
            select 1 from annotation_task t where t.id = new.resource_id
                and (not (new.summary ? 'snapshotId') or exists (
                    select 1 from annotation_snapshot s where s.task_id = t.id and s.id::text = new.summary ->> 'snapshotId')))
        when 'ANNOTATION_SNAPSHOT' then exists (
            select 1 from annotation_snapshot s where s.id = new.resource_id
                and (not (new.summary ? 'taskId') or s.task_id::text = new.summary ->> 'taskId')
                and (new.action <> 'ANNOTATION_SUBMITTED' or (s.source_kind in ('PERSONAL', 'DEMO') and s.owner_id = new.actor_id)))
        when 'SEGMENTATION_VERSION' then exists (
            select 1 from segmentation_version s where s.id = new.resource_id
                and (new.action <> 'UNIFIED_SEGMENTATION_CONFIRMED' or (s.kind = 'UNIFIED' and s.confirmed_by = new.actor_id)))
        when 'GUIDE_VERSION' then exists (select 1 from guide_version g where g.id = new.resource_id)
        when 'METRIC_DEFINITION' then exists (select 1 from metric_definition d where d.id = new.resource_id)
        when 'METRIC_RECORD' then exists (
            select 1 from metric_record r where r.id = new.resource_id and r.recorded_by = new.actor_id
                and (not (new.summary ? 'definitionId') or r.definition_id::text = new.summary ->> 'definitionId'))
        when 'EXPORT_RECORD' then exists (
            select 1 from export_record e where e.id = new.resource_id and e.requested_by = new.actor_id
                and (not (new.summary ? 'snapshotId') or e.snapshot_id::text = new.summary ->> 'snapshotId'))
        when 'USER_ACCOUNT' then exists (select 1 from user_account u where u.id = new.resource_id)
        when 'ROLE_APPLICATION' then exists (select 1 from role_application a where a.id = new.resource_id)
        else false
    end;
    if not valid then
        raise exception 'audit event reference does not match resource context' using errcode = '23503';
    end if;
    return new;
end $$;

create constraint trigger audit_event_reference
    after insert or update of actor_id, action, resource_kind, resource_id, summary on audit_event
    deferrable initially deferred for each row execute function validate_audit_event_reference();
