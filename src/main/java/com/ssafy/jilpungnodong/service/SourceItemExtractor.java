package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.SourceItem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * MCP 클라이언트 콜백이 돌려준 문자열에서 출처(SourceItem)를 꺼낸다.
 *
 * 클라이언트는 도구 결과의 content 목록을 JSON 배열 문자열로 돌려준다.
 * 루프백에서 관찰한 모양: [{"text":"{\"items\":[...]}"}] — 이 text 가 SearchToolResult 의 JSON 이다("type":"text" 키는 없다).
 * 포장 없이 SearchToolResult JSON 이 바로 오는 경우도 받아 준다. 해석할 수 없으면 빈 목록을 돌려주고 예외를 던지지 않는다
 * (출처 수집이 실패해도 도구 호출 자체는 깨지면 안 되기 때문이다).
 */
final class SourceItemExtractor {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private SourceItemExtractor() {
    }

    static List<SourceItem> extract(String toolResult) {
        if (toolResult == null || toolResult.isBlank()) {
            return List.of();
        }
        try {
            List<SourceItem> found = new ArrayList<>();
            collect(MAPPER.readTree(toolResult), found, 0);
            return found;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // 배열이면 원소마다, text 가 있으면 그 문자열을 다시 JSON 으로 읽는다. 깊이를 제한해 비정상 입력에서 무한히 파고들지 않는다.
    private static void collect(JsonNode node, List<SourceItem> found, int depth) {
        if (node == null || depth > 3) {
            return;
        }
        if (node.isArray()) {
            for (JsonNode element : node) {
                collect(element, found, depth + 1);
            }
        } else if (node.isObject() && node.has("items")) {
            // SearchToolResult 전체가 아니라 items 만 읽는다. similarityThreshold 는 출처 수집에 필요 없고,
            // 이 필드가 없는 예전 JSON 도 받아야 한다(primitive double 이라 통째로 바인딩하면 없을 때 실패한다).
            SourceItem[] items = MAPPER.treeToValue(node.get("items"), SourceItem[].class);
            if (items != null) {
                // null 원소가 있으면 List.copyOf 가 던져 전체를 빈 목록으로 돌린다(SearchToolResult 로 바인딩하던 때와 같다).
                found.addAll(List.copyOf(Arrays.asList(items)));
            }
        } else if (node.isObject() && node.path("text").isString()) {
            collect(MAPPER.readTree(node.path("text").asString()), found, depth + 1);
        }
    }
}
