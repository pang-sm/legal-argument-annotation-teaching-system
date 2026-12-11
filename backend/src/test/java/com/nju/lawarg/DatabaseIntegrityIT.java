package com.nju.lawarg;

import com.nju.lawarg.common.Hashes;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Bypasses services deliberately: invalid cross-object references must fail in PostgreSQL. */
class DatabaseIntegrityIT extends SupportFlows {
    @ParameterizedTest
    @ValueSource(strings = {"draft-seg", "snapshot-seg", "seg-scope", "active-proposal", "personal-final",
            "export-task", "decision-previous", "final-mapping", "formal-double-role", "frozen-document", "frozen-validity",
            "receipt-result", "receipt-kind", "audit-resource", "audit-owner"})
    void databaseRejectsInvalidReferencesAndFrozenMutation(String mutation) {
        World world = world("db-guard");
        UUID a = UUID.fromString(createFormalTask(world, "A").get("id").toString());
        UUID b = UUID.fromString(createFormalTask(world, "B").get("id").toString());
        UUID segA = segmentation(a, world.scopeId(), world.adjudicatorId(), false);
        UUID segB = segmentation(b, world.scopeId(), world.adjudicatorId(), false);
        UUID snapA = snapshot(a, segA, world, true);
        UUID snapB = snapshot(b, segB, world, false);
        Runnable invalid = switch (mutation) {
            case "draft-seg" -> () -> jdbc.update("insert into annotation_draft(id,task_id,owner_id,seg_version_id,guide_version_id,payload,content_hash) values(?,?,?,?,?,'{}',?)",
                    UUID.randomUUID(), a, world.annotatorAId(), segB, world.guideId(), Hashes.sha256("x"));
            case "snapshot-seg" -> () -> snapshot(a, segB, world, false);
            case "seg-scope" -> () -> segmentation(a, fixtures.document(world.creatorId(), "其他范围", false).scopeId(), world.adjudicatorId(), false);
            case "active-proposal" -> () -> jdbc.update("update annotation_task set active_seg_id=? where id=?",
                    segmentation(a, world.scopeId(), world.annotatorAId(), true), a);
            case "personal-final" -> () -> jdbc.update("update annotation_task set current_final_id=? where id=?", snapA, a);
            case "export-task" -> () -> jdbc.update("insert into export_record(id,task_id,snapshot_id,format,requested_by,state,error_code) values(?,?,?,'JSON',?,'FAILED','TEST')",
                    UUID.randomUUID(), a, snapB, world.creatorId());
            case "decision-previous" -> {
                UUID decision = UUID.randomUUID();
                jdbc.update("insert into adjudication_decision(id,task_id,seg_version_id,target_kind,target_key,action,reason,decided_by) values(?,?,?,'GRAPH','GRAPH','CONFIRM_GRAPH','复核',?)",
                        decision, b, segB, world.adjudicatorId());
                yield () -> jdbc.update("insert into adjudication_decision(id,task_id,seg_version_id,target_kind,target_key,action,reason,decided_by,previous_decision_id) values(?,?,?,'GRAPH','GRAPH','REVOKE','撤销',?,?)",
                        UUID.randomUUID(), a, segA, world.adjudicatorId(), decision);
            }
            case "final-mapping" -> {
                UUID decision = UUID.randomUUID();
                jdbc.update("insert into adjudication_decision(id,task_id,seg_version_id,target_kind,target_key,action,reason,decided_by) values(?,?,?,'GRAPH','GRAPH','CONFIRM_GRAPH','复核',?)",
                        decision, a, segA, world.adjudicatorId());
                yield () -> jdbc.update("insert into final_snapshot_decision(final_snapshot_id,decision_id) values(?,?)", snapB, decision);
            }
            case "formal-double-role" -> () -> jdbc.update("insert into task_member(id,task_id,user_id,member_kind) values(?,?,?,'ANNOTATOR')",
                    UUID.randomUUID(), a, world.adjudicatorId());
            case "receipt-result", "receipt-kind" -> () -> jdbc.update("""
                    insert into operation_receipt
                        (id, actor_id, scope_kind, scope_id, operation_id, request_hash, result_id, result_kind)
                    values (?, ?, 'TASK', ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), world.annotatorAId(), a, UUID.randomUUID(), Hashes.sha256("guard"),
                    mutation.equals("receipt-result") ? snapB : snapA,
                    mutation.equals("receipt-result") ? "ANNOTATION_SNAPSHOT" : "NOT_A_RESOURCE");
            case "audit-resource", "audit-owner" -> () -> jdbc.update("""
                    insert into audit_event (id, actor_id, action, resource_kind, resource_id, summary)
                    values (?, ?, 'ANNOTATION_SUBMITTED', 'ANNOTATION_SNAPSHOT', ?, jsonb_build_object('taskId', ?::text))
                    """, UUID.randomUUID(), world.annotatorAId(),
                    mutation.equals("audit-owner") ? snapB : UUID.randomUUID(), a);
            case "frozen-document" -> () -> jdbc.update("update document_revision set frozen_text='篡改原文' where id=(select document_revision_id from reason_scope where id=?)", world.scopeId());
            case "frozen-validity" -> {
                UUID event = UUID.randomUUID();
                jdbc.update("insert into version_validity(id,object_kind,object_id,state,changed_by) values(?,'ANNOTATION_SNAPSHOT',?,'STALE',?)",
                        event, snapA, world.adjudicatorId());
                yield () -> jdbc.update("update version_validity set state='VALID' where id=?", event);
            }
            default -> throw new AssertionError(mutation);
        };
        assertThatThrownBy(invalid::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private UUID segmentation(UUID task, UUID scope, UUID actor, boolean proposal) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into segmentation_version(id,task_id,scope_id,kind,state,owner_id,confirmed_by,content_hash) values(?,?,?,?,?,?,?,?)",
                id, task, scope, proposal ? "PROPOSAL" : "UNIFIED", proposal ? "DRAFT" : "CONFIRMED",
                proposal ? actor : null, proposal ? null : actor, Hashes.sha256("seg"));
        return id;
    }

    private UUID snapshot(UUID task, UUID seg, World world, boolean personal) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into annotation_snapshot(id,task_id,owner_id,source_kind,seg_version_id,guide_version_id,content_hash) values(?,?,?,?,?,?,?)",
                id, task, personal ? world.annotatorAId() : null, personal ? "PERSONAL" : "FINAL", seg,
                world.guideId(), Hashes.sha256("snap"));
        return id;
    }

    @org.junit.jupiter.api.Test
    void relationArgumentsRejectBothEmptyBothPresentSelfAndCrossSnapshot() {
        Flow flow = prepareFlow("argument-db", "SF", "SF");
        UUID first = UUID.fromString(flow.snapshotA());
        UUID second = UUID.fromString(flow.snapshotB());
        UUID root = UUID.fromString(flow.relationNodeA());
        UUID foreign = jdbc.queryForObject("select node_id from relation_expr where snapshot_id = ? limit 1", UUID.class, second);
        UUID segment = UUID.fromString(flow.segmentIds().getFirst());
        String insert = "insert into relation_argument(snapshot_id,parent_node_id,arg_index,segment_id,child_node_id) values(?,?,10,?,?)";
        for (Object[] args : java.util.List.of(
                new Object[]{first, root, null, null},
                new Object[]{first, root, segment, root},
                new Object[]{first, root, null, root},
                new Object[]{first, root, null, foreign})) {
            assertThatThrownBy(() -> jdbc.update(insert, args)).isInstanceOf(DataIntegrityViolationException.class);
        }
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
                "select count(*) from relation_argument where snapshot_id=? and parent_node_id=? and arg_index=10",
                Integer.class, first, root)).isZero();
    }
}
