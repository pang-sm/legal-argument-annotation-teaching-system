package com.nju.lawarg.identity.application;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;

/**
 * CSRF 令牌与会话绑定：token = Base64Url(HMAC-SHA256(secret, sessionId))。
 * 令牌只在内存中使用，不写入 localStorage；会话失效即令牌失效。
 */
public final class CsrfTokens {

    private CsrfTokens() {
    }

    public static String forSession(UUID sessionId, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal(sessionId.toString().getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("CSRF 令牌生成失败", e);
        }
    }

    public static boolean matches(String provided, UUID sessionId, String secret) {
        if (provided == null) {
            return false;
        }
        String expected = forSession(sessionId, secret);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }
}
