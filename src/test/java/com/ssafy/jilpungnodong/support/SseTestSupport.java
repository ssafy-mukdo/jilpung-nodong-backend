package com.ssafy.jilpungnodong.support;

import java.util.ArrayList;
import java.util.List;

/**
 * SSE 응답 본문을 이벤트 목록으로 나눈다. Spring 은 "event:meta" 처럼 콜론 뒤에 공백 없이 쓰고, 다른 구현은 공백을 두기도 해서
 * 콜론 뒤 공백 한 칸은 있어도 없어도 같게 읽는다.
 */
public final class SseTestSupport {

    private SseTestSupport() {
    }

    public record SseEvent(String name, String data) {
    }

    public static List<SseEvent> parse(String body) {
        List<SseEvent> events = new ArrayList<>();
        String name = null;
        StringBuilder data = null;

        for (String line : body.split("\n", -1)) {
            if (line.isEmpty()) {
                if (name != null || data != null) {
                    events.add(new SseEvent(name, data == null ? "" : data.toString()));
                }
                name = null;
                data = null;
            } else if (line.startsWith("event:")) {
                name = value(line, "event:".length());
            } else if (line.startsWith("data:")) {
                String value = value(line, "data:".length());
                data = data == null ? new StringBuilder(value) : data.append('\n').append(value);
            }
        }
        return events;
    }

    private static String value(String line, int prefixLength) {
        String value = line.substring(prefixLength);
        return value.startsWith(" ") ? value.substring(1) : value;
    }
}
