package com.nju.lawarg.support;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

import java.io.IOException;
import java.io.UncheckedIOException;

/** 全部集成测试共享一个真实 PostgreSQL 实例，验证 SQL、约束与事务。 */
public final class TestDatabase {

    private static EmbeddedPostgres instance;
    private static String url;

    private TestDatabase() {
    }

    public static synchronized String url() {
        if (url == null) {
            try {
                instance = EmbeddedPostgres.builder().start();
                url = instance.getJdbcUrl("postgres", "postgres");
            } catch (IOException e) {
                throw new UncheckedIOException("无法启动嵌入式 PostgreSQL", e);
            }
        }
        return url;
    }
}
