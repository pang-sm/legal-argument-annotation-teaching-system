package com.nju.lawarg;

import com.nju.lawarg.support.TestDatabase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/** Upgrade real V1 rows whose UUID and insertion orders differ at equal timestamps. */
class MigrationUpgradeIT {
    private Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(TestDatabase.url(), "postgres", "")
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").target(target).load();
    }

    @Test
    void migrationPreservesLegacyDecisionOrderAndAppendsFutureDecisions() throws Exception {
        String schema = "upgrade_" + UUID.randomUUID().toString().replace("-", "");
        flyway(schema, "1").migrate();
        UUID id = UUID.randomUUID();
        try (var connection = DriverManager.getConnection(TestDatabase.url(), "postgres", "")) {
            connection.setSchema(schema);
            try (var sql = connection.createStatement()) {
                sql.execute("insert into user_account(id,login_name,display_name,password_hash,status) values('"+id+"','legacy','test','fixture','ACTIVE')");
                sql.execute("insert into guide_version(id,version_code,source_hash,state) values('"+id+"','legacy',repeat('a',64),'ACTIVE')");
                sql.execute("insert into case_document(id,document_type,title,answer_public,created_by) values('"+id+"','ORDINARY','synthetic',false,'"+id+"')");
                sql.execute("insert into document_revision(id,document_id,revision_no,frozen_text,text_hash) values('"+id+"','"+id+"',1,'甲',repeat('a',64))");
                sql.execute("insert into reason_scope(id,document_revision_id,start_cp,end_cp,confirmed_by,scope_hash) values('"+id+"','"+id+"',0,1,'"+id+"',repeat('a',64))");
                sql.execute("insert into annotation_task(id,name,scope_id,guide_version_id,kind,created_by) values('"+id+"','legacy','"+id+"','"+id+"','FORMAL','"+id+"')");
                sql.execute("insert into segmentation_version(id,task_id,scope_id,kind,state,confirmed_by,content_hash) values('"+id+"','"+id+"','"+id+"','UNIFIED','CONFIRMED','"+id+"',repeat('a',64))");
                for (int suffix : List.of(2, 1)) {
                    sql.execute("insert into adjudication_decision(id,task_id,seg_version_id,target_kind,target_key,action,decided_value,reason,decided_by,created_at) values('"+new UUID(0,suffix)+"','"+id+"','"+id+"','ELEMENT','P1','RELABEL','{\"labelCode\":\"SF\"}','legacy','"+id+"','2020-01-01T00:00:00Z')");
                }
            }
        }
        flyway(schema, "2").migrate();
        try (var connection = DriverManager.getConnection(TestDatabase.url(), "postgres", "")) {
            connection.setSchema(schema);
            try (var sql = connection.createStatement()) {
                var ordered = new ArrayList<UUID>();
                try (var rows = sql.executeQuery("select id from adjudication_decision order by decision_order")) {
                    while (rows.next()) { ordered.add(rows.getObject(1, UUID.class)); }
                }
                assertThat(ordered).containsExactly(new UUID(0,1), new UUID(0,2));
                sql.execute("insert into adjudication_decision(id,task_id,seg_version_id,target_kind,target_key,action,reason,decided_by) values('"+new UUID(0,3)+"','"+id+"','"+id+"','GRAPH','GRAPH','CONFIRM_GRAPH','new','"+id+"')");
                try (var rows = sql.executeQuery("select decision_order from adjudication_decision where id='"+new UUID(0,3)+"'")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong(1)).isEqualTo(3);
                }
            }
        }
    }

    @Test
    void conflictingLegacyActiveGuidesRequireReviewAndKeepBothVersions() throws Exception {
        String database = "guide_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(TestDatabase.url(), "postgres", "");
             var sql = connection.createStatement()) {
            sql.execute("create database " + database);
        }
        String url = TestDatabase.url().replace("/postgres", "/" + database);
        var migrations = Flyway.configure().dataSource(url, "postgres", "").target("4").load();
        migrations.migrate();
        try (var connection = DriverManager.getConnection(url, "postgres", "");
             var sql = connection.createStatement()) {
            sql.execute("""
                    insert into guide_version(id,version_code,source_hash,state)
                    select gen_random_uuid(), n::text, repeat('a',64), 'ACTIVE' from generate_series(1,2) n
                    """);
            assertThatThrownBy(() -> Flyway.configure().dataSource(url, "postgres", "").target("5").load().migrate())
                    .hasStackTraceContaining("uq_guide_version_active");
            try (var rows = sql.executeQuery("select count(*) from guide_version where state='ACTIVE'")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(2);
            }
        }
    }

    @Test
    void ambiguousLegacyValidityStopsUpgradeForExplicitReview() throws Exception {
        String schema = "ambiguous_" + UUID.randomUUID().toString().replace("-", "");
        flyway(schema, "1").migrate();
        UUID id = UUID.randomUUID();
        try (var connection = DriverManager.getConnection(TestDatabase.url(), "postgres", "")) {
            connection.setSchema(schema);
            try (var sql = connection.createStatement()) {
                sql.execute("insert into user_account(id,login_name,display_name,password_hash,status) values('"+id+"','legacy','test','fixture','ACTIVE')");
                for (String state : List.of("VALID", "STALE")) {
                    sql.execute("insert into version_validity(id,object_kind,object_id,state,changed_by,created_at) values('"+UUID.randomUUID()+"','ANNOTATION_SNAPSHOT','"+id+"','"+state+"','"+id+"','2020-01-01T00:00:00Z')");
                }
            }
        }
        assertThatThrownBy(() -> flyway(schema, "2").migrate())
                .hasStackTraceContaining("ambiguous legacy validity");
    }

    @Test
    void upgradesAuditedDemoOnlyAndKeepsUnverifiedLegacyEvidencePrivate() throws Exception {
        String schema = "demo_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        flyway(schema, "12").migrate();
        UUID shared = UUID.randomUUID(), audited = UUID.randomUUID(), unverified = UUID.randomUUID();
        try (var connection = DriverManager.getConnection(TestDatabase.url(), "postgres", "")) {
            connection.setSchema(schema);
            try (var sql = connection.createStatement()) {
                sql.execute("""
                        insert into user_account(id,login_name,display_name,password_hash,status)
                        values ('%1$s','legacy-reviewer','历史审核人','fixture','ACTIVE');
                        insert into guide_version(id,version_code,source_hash,state)
                        values ('%1$s','legacy',repeat('a',64),'ACTIVE');
                        insert into case_document(id,document_type,title,answer_public,created_by)
                        values ('%1$s','ORDINARY','合成示范',true,'%1$s');
                        insert into document_revision(id,document_id,revision_no,frozen_text,text_hash)
                        values ('%1$s','%1$s',1,'甲',repeat('a',64));
                        insert into reason_scope(id,document_revision_id,start_cp,end_cp,confirmed_by,scope_hash)
                        values ('%1$s','%1$s',0,1,'%1$s',repeat('a',64))
                        """.formatted(shared));
                for (UUID task : List.of(audited, unverified)) {
                    sql.execute("""
                            insert into annotation_task(id,name,scope_id,guide_version_id,kind,created_by,demo_state)
                            values ('%1$s','合成示范','%2$s','%2$s','DEMO','%2$s','PUBLISHED');
                            insert into task_member(id,task_id,user_id,member_kind,assigned_at)
                            values (gen_random_uuid(),'%1$s','%2$s','ADJUDICATOR','2025-01-01');
                            insert into segmentation_version(id,task_id,scope_id,kind,state,confirmed_by,content_hash)
                            values ('%1$s','%1$s','%2$s','UNIFIED','CONFIRMED','%2$s',repeat('b',64));
                            insert into annotation_snapshot(id,task_id,source_kind,seg_version_id,guide_version_id,
                                content_hash,submitted_at)
                            values ('%1$s','%1$s','FINAL','%1$s','%2$s',repeat('c',64),'2025-01-02');
                            update annotation_task set active_seg_id = '%1$s', current_final_id = '%1$s' where id = '%1$s'
                            """.formatted(task, shared));
                }
                sql.execute("""
                        insert into audit_event(id,actor_id,action,resource_kind,resource_id,summary,occurred_at)
                        values (gen_random_uuid(),'%1$s','DEMO_PUBLISHED','ANNOTATION_TASK','%2$s',
                            '{"note":"已核对合成示范"}','2025-01-03')
                        """.formatted(shared, audited));
                sql.execute("""
                        insert into teaching_activity(id,name,teacher_id,scope_id,guide_version_id,state,segment_plan,
                            demo_task_id,demo_final_snapshot_id,standard_seg_version_id)
                        values ('%1$s','旧活动','%3$s','%3$s','%3$s','OPEN','[]','%1$s','%1$s','%1$s'),
                               ('%2$s','可验证旧活动','%3$s','%3$s','%3$s','OPEN','[]','%2$s','%2$s','%2$s'),
                               ('%3$s','无绑定旧活动','%3$s','%3$s','%3$s','OPEN','[]',null,null,null);
                        insert into activity_member(id,activity_id,learner_id,eligibility)
                        values ('%1$s','%1$s','%3$s','STUDENT');
                        insert into training_attempt(id,activity_id,learner_id,payload,revision,state)
                        values ('%1$s','%1$s','%3$s','{}',4,'SUBMITTED');
                        insert into training_snapshot(id,attempt_id,payload,content_hash)
                        values ('%1$s','%1$s','{}',repeat('e',64));
                        insert into teaching_note(id,activity_id,source_feedback_ids,note_kind,content,created_by)
                        values ('%1$s','%1$s','[]','DIFFICULT_ITEM','历史记录','%3$s')
                        """.formatted(unverified, audited, shared));
            }
        }
        flyway(schema, "19").migrate();
        flyway(schema, "20").migrate();
        flyway(schema, "21").migrate();
        try (var connection = DriverManager.getConnection(TestDatabase.url(), "postgres", "")) {
            connection.setSchema(schema);
            try (var sql = connection.createStatement()) {
                try (var rows = sql.executeQuery("""
                        select t.id,t.demo_state,t.current_final_id,t.published_demo_id,s.source_kind,p.legacy_audit_id
                        from annotation_task t join annotation_snapshot s on s.task_id=t.id
                        left join demo_publication p on p.snapshot_id=s.id
                        order by t.published_demo_id nulls last
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getObject("id", UUID.class)).isEqualTo(audited);
                    assertThat(rows.getString("source_kind")).isEqualTo("DEMO");
                    assertThat(rows.getObject("published_demo_id", UUID.class)).isEqualTo(audited);
                    assertThat(rows.getObject("current_final_id")).isNull();
                    assertThat(rows.getObject("legacy_audit_id")).isNotNull();
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getObject("id", UUID.class)).isEqualTo(unverified);
                    assertThat(rows.getString("demo_state")).isEqualTo("PREPARING");
                    assertThat(rows.getString("source_kind")).isEqualTo("FINAL");
                    assertThat(rows.getObject("published_demo_id")).isNull();
                }
                try (var rows = sql.executeQuery("""
                        select state, revision, demo_final_snapshot_id, segment_plan::text
                        from teaching_activity order by name
                        """)) {
                    var states = new ArrayList<String>();
                    while (rows.next()) {
                        UUID binding = rows.getObject("demo_final_snapshot_id", UUID.class);
                        states.add(rows.getString("state") + ":" + rows.getLong("revision") + ":" + binding);
                        assertThat(rows.getString("segment_plan")).isEqualTo("[]");
                    }
                    assertThat(states).containsExactlyInAnyOrder(
                            "OPEN:0:" + audited, "CLOSED:1:" + unverified, "CLOSED:1:null");
                }
                try (var rows = sql.executeQuery("select issue_id, version_no, content from teaching_note")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getObject(1, UUID.class)).isEqualTo(unverified);
                    assertThat(rows.getInt(2)).isEqualTo(1);
                    assertThat(rows.getString(3)).isEqualTo("历史记录");
                }
                try (var rows = sql.executeQuery("""
                        select a.attempt_no,a.revision,a.member_id,a.seg_version_id,s.id
                        from training_attempt a join training_snapshot s on s.attempt_id=a.id
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                    assertThat(rows.getInt(2)).isEqualTo(4);
                    assertThat(rows.getObject(3, UUID.class)).isEqualTo(unverified);
                    assertThat(rows.getObject(4, UUID.class)).isEqualTo(unverified);
                    assertThat(rows.getObject(5, UUID.class)).isEqualTo(unverified);
                }
            }
        }
    }
}
