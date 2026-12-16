package com.ssafy.jilpungnodong.service.chat;

import com.ssafy.jilpungnodong.dto.search.SourceItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 한 번의 질문(요청) 동안 MCP 도구가 돌려준 출처를 모은다. 도구 호출은 스트리밍 스레드에서 일어나므로 동기화한다.
 * (type, id) 가 같은 출처는 한 번만 담고, 처음 나온 순서를 유지한다. 요청마다 새로 만들어 쓴다.
 */
public final class SourceCollector {

    private final Map<String, SourceItem> items = new LinkedHashMap<>();

    public synchronized void addAll(List<SourceItem> found) {
        for (SourceItem item : found) {
            items.putIfAbsent(item.type() + ":" + item.id(), item);
        }
    }

    /** 지금까지 모은 출처의 복사본 */
    public synchronized List<SourceItem> snapshot() {
        return new ArrayList<>(items.values());
    }
}
