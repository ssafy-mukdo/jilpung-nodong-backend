package com.ssafy.jilpungnodong.dto.chat;

import com.ssafy.jilpungnodong.service.SourceCollector;

import reactor.core.publisher.Flux;

/**
 * 어시스턴트 응답 한 건. content 는 답변 텍스트 조각이고, sources 는 content 가 끝난 뒤(도구 호출이 모두 끝난 뒤)
 * snapshot() 으로 읽는다. 저장과 SSE 전송은 호출하는 쪽의 몫이다.
 */
public record AssistantStream(Flux<String> content, SourceCollector sources) {
}
