package com.ssafy.jilpungnodong.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.support.UsageCalculator;
import org.springframework.core.Ordered;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

/**
 * 모델 호출마다 모델 이름과 토큰 사용량을 LlmUsageLedger 에 적는다. 요청마다 새로 만들어 ledger 를 들고 있게 한다.
 *
 * 순서는 도구 호출 루프(ToolCallingAdvisor)보다 안쪽, 실제 모델 호출(ChatModelStreamAdvisor)보다 바깥이다. 루프는 도구를
 * 부를 때마다 안쪽 체인을 다시 부르므로 이 advisor 는 모델 호출 한 번에 한 번 실행된다. 루프 바깥에서는 이전 라운드의
 * 사용량이 누적된 값이 보이지만, 이 위치에서는 호출 하나의 원본 사용량이 보인다.
 *
 * 사용량이 없는 응답(스트림 중간 조각)은 0 으로 오므로 UsageCalculator.isEmpty 로 가려 건너뛴다. 끝까지 사용량이 오지
 * 않은 호출은 null 로 남는다. 호출 시작은 구독 시점에 기록한다. 취소나 오류로 끝나도 호출은 이미 시작된 것으로 센다.
 */
@Slf4j
public final class LlmUsageAdvisor implements StreamAdvisor {

    private final LlmUsageLedger ledger;

    public LlmUsageAdvisor(LlmUsageLedger ledger) {
        this.ledger = ledger;
    }

    @Override
    public String getName() {
        return "LlmUsageAdvisor";
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE - 1;
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return Flux.defer(() -> {
            LlmCall call = ledger.begin();
            return chain.nextStream(request).doOnNext(response -> report(call, response));
        });
    }

    /** 지표 수집은 부가 기능이라 어떤 실패도 답변 스트림으로 흘리지 않는다. 로그에는 응답 내용을 남기지 않는다. */
    private void report(LlmCall call, ChatClientResponse response) {
        try {
            ChatResponse chatResponse = response.chatResponse();
            if (chatResponse == null) {
                return;
            }
            ChatResponseMetadata metadata = chatResponse.getMetadata();
            if (metadata == null) {
                return;
            }

            // 사용량이 없는 조각도 모델 이름은 들고 있다. 이름은 응답에서 읽은 값만 쓴다.
            String model = metadata.getModel();
            if (StringUtils.hasText(model)) {
                call.reportModel(model);
            }

            Usage usage = metadata.getUsage();
            if (UsageCalculator.isEmpty(usage)) {
                return;
            }
            Integer inputTokens = usage.getPromptTokens();
            Integer outputTokens = usage.getCompletionTokens();
            if (inputTokens != null && outputTokens != null) {
                call.reportTokens(inputTokens, outputTokens);
            }
        } catch (RuntimeException exception) {
            log.warn("Recording LLM usage failed.", exception);
        }
    }
}
