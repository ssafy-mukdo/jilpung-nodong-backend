package com.ssafy.jilpungnodong.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * /mcp 내부 호출용 공유 토큰. 설정값(mcp.internal-token)이 비어 있으면 기동 시 무작위 토큰을 만든다(fail closed).
 * 필터(검증)와 MCP 클라이언트 커스터마이저(전송)가 같은 인스턴스를 쓰므로 설정 없이도 같은 JVM 루프백은 동작하고,
 * 바깥에서는 토큰을 알 수 없어 거부된다. 값은 로그에 남기지 않는다.
 */
public final class McpInternalToken {

    private final String value;
    private final byte[] digest;
    private final boolean generated;

    public McpInternalToken(String configured) {
        this.generated = configured == null || configured.isBlank();
        this.value = generated ? randomToken() : configured;
        this.digest = sha256(value);
    }

    public String value() {
        return value;
    }

    public boolean generated() {
        return generated;
    }

    /** 길이와 무관하게 같은 시간이 걸리도록 SHA-256 다이제스트끼리 비교한다. */
    public boolean matches(String presented) {
        return presented != null && MessageDigest.isEqual(sha256(presented), digest);
    }

    @Override
    public String toString() {
        return "McpInternalToken[REDACTED]";
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
