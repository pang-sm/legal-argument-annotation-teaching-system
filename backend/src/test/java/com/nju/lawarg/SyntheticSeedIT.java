package com.nju.lawarg;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SyntheticSeedIT {
    private static EmbeddedPostgres postgres;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        postgres = EmbeddedPostgres.builder().start();
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
        registry.add("lawarg.seed.enabled", () -> "true");
    }

    @Autowired JdbcTemplate jdbc;

    @Test
    void initializesBothFictionalDocumentsAndTasks() {
        assertNull(getClass().getClassLoader().getResource("seed/case-ordinary.txt"));
        assertNull(getClass().getClassLoader().getResource("seed/case-guiding.txt"));
        assertEquals(2, jdbc.queryForObject("select count(*) from document_revision where frozen_text like '【虚构教学示例】%'", Integer.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from annotation_task where kind in ('DEMO','FORMAL')", Integer.class));
    }

    @AfterAll
    static void closeDatabase() throws IOException {
        if (postgres != null) postgres.close();
    }
}
