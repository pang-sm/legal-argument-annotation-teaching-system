package com.nju.lawarg.support;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class AbstractIntegrationTest {

    protected static final String DEMO_PASSWORD = "demo1234";

    @Autowired
    protected TestRestTemplate rest;

    @Autowired
    protected JdbcTemplate jdbc;

    private static final Path STORAGE;

    static {
        try {
            STORAGE = Files.createTempDirectory("lawarg-test-storage");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", TestDatabase::url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
        registry.add("lawarg.storage.dir", () -> STORAGE.toString());
        registry.add("lawarg.seed.enabled", () -> "false");
        registry.add("lawarg.security.csrf-secret", () -> "test-csrf-secret");
        registry.add("lawarg.session.ttl", () -> "PT8H");
    }

    /** 每个测试用例生成唯一账号名，避免跨用例冲突。 */
    protected String uniqueLogin(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
