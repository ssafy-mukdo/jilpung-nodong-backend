package com.ssafy.jilpungnodong.dto.search;

import java.util.List;

/** MCP 검색 도구의 응답 본문. 찾은 게 없으면 items 가 빈 목록이다. */
public record SearchToolResult(List<SourceItem> items) {

    public SearchToolResult {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
