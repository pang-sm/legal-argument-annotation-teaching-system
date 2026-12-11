package com.nju.lawarg.identity.application;

import com.nju.lawarg.common.Json;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Credential-bearing receipts store a server-keyed digest of the request. */
@Component
public class CredentialReceiptHash {
    private final SecretKeySpec secret;

    public CredentialReceiptHash(@Value("${lawarg.security.csrf-secret:dev-only-change-me}") String secret) {
        this.secret = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public String forRequest(UUID operation, String purpose, Object payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(secret);
            String canonical = Json.write(List.of("identity-receipt", purpose, operation, payload));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法计算请求摘要", e);
        }
    }
}
