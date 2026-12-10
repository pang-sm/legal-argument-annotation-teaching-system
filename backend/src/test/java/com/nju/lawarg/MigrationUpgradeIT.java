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
}
