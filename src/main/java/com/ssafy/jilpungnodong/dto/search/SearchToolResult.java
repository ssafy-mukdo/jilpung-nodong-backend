package com.ssafy.jilpungnodong.dto.search;

import java.util.List;

/**
 * MCP 검색 도구의 응답 본문. 찾은 게 없으면 items 가 빈 목록이다.
 * similarityThreshold 는 그 도구가 "기준 충족"으로 보는 유사도(1 - 코사인 거리)로, 각 item 의 similarity 와 비교하는 값이다.
 */
public record SearchToolResult(List<SourceItem> items, double similarityThreshold) {

    public SearchToolResult {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
