package com.nju.lawarg.bootstrap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("production")
final class ProductionSettings {
    ProductionSettings(@Value("${spring.datasource.password}") String password,
                       @Value("${lawarg.security.csrf-secret}") String csrfSecret) {
        if (password.isBlank() || password.equals("changeme_local_dev")) {
            throw new IllegalStateException("正式部署需要单独配置数据库口令");
        }
        if (csrfSecret.length() < 32 || csrfSecret.equals("local-dev-csrf-secret-change-me")) {
            throw new IllegalStateException("正式部署需要单独配置至少 32 字符的 CSRF 密钥");
        }
    }
}
