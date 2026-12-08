package com.nju.lawarg;

import com.nju.lawarg.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SmokeIT extends AbstractIntegrationTest {

    @Test
    void applicationStartsAndSchemaIsMigrated() {
        Map<?, ?> health = rest.getForObject("/api/v1/health", Map.class);
        assertThat(health.get("status")).isEqualTo("UP");
        assertThat(health.get("database")).isEqualTo("UP");

        Integer tables = jdbc.queryForObject("select count(*) from information_schema.tables "
                + "where table_schema = 'public' and table_name in ('annotation_task','annotation_snapshot',"
                + "'adjudication_decision','training_feedback')", Integer.class);
        assertThat(tables).isEqualTo(4);
    }
}
