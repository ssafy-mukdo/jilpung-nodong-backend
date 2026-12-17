package com.ssafy.jilpungnodong.security;

import java.net.URI;
import java.util.Locale;

/**
 * MCP 클라이언트가 보내려는 주소가 "이 서버 자신"의 /mcp 인지 판단한다.
 * 내부 토큰(X-Mcp-Internal-Token)은 자기 자신에게 가는 요청에만 붙여야 하므로, 다른 MCP 서버에 접속하도록
 * 설정이 바뀌더라도 토큰이 바깥으로 새지 않게 하는 안전장치다.
 *
 * 자기 자신 주소는 접속 주소(origin, 예: http://localhost:8080)와 컨텍스트 경로를 포함한 전체 엔드포인트 경로
 * (예: /app/mcp)를 합친 것이다. mcp-core 가 요청 주소를 만드는 방식(origin.resolve(endpoint))과 똑같이 합친다.
 * 스킴, 호스트, 포트(기본 포트는 80/443 으로 간주)가 같고 요청 경로가 엔드포인트 경로와 같거나 그 하위(/ 경계)일 때만
 * true 다. 엔드포인트가 비어 있거나 / 뿐이면 모든 경로가 자기 자신이 되어 버리므로 항상 false 다.
 * localhost 와 127.0.0.1 처럼 이름이 다르면 같은 곳으로 보지 않는다.
 *
 * 경로에 인코딩된 점(%2e)이나 슬래시(%2f, %5c)가 있으면, 디코딩과 정규화 차이를 이용한 우회를 막으려고 자기 자신으로 보지 않는다.
 */
public final class McpSelfEndpointMatcher {

    private final URI self;

    /** origin 이 비어 있거나 http/https 절대 주소가 아니면, 또는 엔드포인트 경로가 없으면 어떤 주소도 자기 자신으로 보지 않는다. */
    public McpSelfEndpointMatcher(String origin, String endpoint) {
        this.self = parse(origin, endpoint);
    }

    public boolean isSelf(URI target) {
        if (self == null || hasEncodedPathTricks(target)) {
            return false;
        }

        URI normalized = normalize(target);
        if (normalized == null) {
            return false;
        }

        return self.getScheme().equalsIgnoreCase(normalized.getScheme())
                && self.getHost().equalsIgnoreCase(normalized.getHost())
                && port(self) == port(normalized)
                && underPath(normalized.getPath(), self.getPath());
    }

    private static URI parse(String origin, String endpoint) {
        if (origin == null || origin.isBlank() || endpoint == null || endpoint.isBlank()) {
            return null;
        }

        try {
            URI base = normalize(URI.create(origin.trim()));
            if (base == null || hasEncodedPathTricks(base)) {
                return null;
            }

            URI endpointUri = URI.create(endpoint.trim());
            if (hasEncodedPathTricks(endpointUri)) {
                return null;
            }

            URI resolved = normalize(base.resolve(endpointUri));
            // 엔드포인트가 비거나 / 뿐이면 어떤 경로든 자기 자신이 되므로 아무것도 자기 자신으로 보지 않는다.
            if (resolved == null || trimTrailingSlash(resolved.getPath()).isEmpty()) {
                return null;
            }

            return resolved;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // 상대 주소, 호스트 없는 주소, http/https 가 아닌 주소는 비교 대상이 아니다. ".." 로 경로를 속이지 못하게 정규화한다.
    private static URI normalize(URI uri) {
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            return null;
        }

        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return null;
        }

        return uri.normalize();
    }

    // 디코딩 전 경로(raw)에 %2e(.), %2f(/), %5c(\)가 있으면 서버가 해석하는 경로와 여기서 비교하는 경로가 달라질 수 있다.
    private static boolean hasEncodedPathTricks(URI uri) {
        String rawPath = uri == null ? null : uri.getRawPath();
        if (rawPath == null) {
            return false;
        }

        String lower = rawPath.toLowerCase(Locale.ROOT);
        return lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c");
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    // 경로 구간 단위로 비교한다. 엔드포인트가 /app/mcp 이면 /app/mcp, /app/mcp/x 는 맞고 /app/mcpx, /app 은 아니다.
    private static boolean underPath(String path, String endpointPath) {
        String base = trimTrailingSlash(endpointPath == null ? "" : endpointPath);
        String target = path == null ? "" : path;
        return !base.isEmpty() && (target.equals(base) || target.startsWith(base + "/"));
    }

    private static String trimTrailingSlash(String path) {
        int end = path == null ? 0 : path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end--;
        }

        return path == null ? "" : path.substring(0, end);
    }
}
