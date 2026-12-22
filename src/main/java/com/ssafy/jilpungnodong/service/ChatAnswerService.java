package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.faq.FaqRoutingMetrics;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;

import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/** 일반 채팅과 관리자 비교에서 공유하는 답변 선택 및 생성 경로. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatAnswerService {

    private static final String RESPONSE_TYPE_LLM = "LLM";
    private static final int MAX_CAUSE_DEPTH = 10;

    // MCP 클라이언트를 끄면(spring.ai.mcp.client.enabled=false) McpChatService 빈이 없다.
    private final ObjectProvider<McpChatService> mcpChatServiceProvider;
    private final FaqService faqService;
    private final FaqAnswerDecisionService faqAnswerDecisionService;

    PreparedAnswer prepare(String question, boolean optimized) {
        FaqRouting routing = optimized ? route(question) : null;
        FaqMatch faq = routing != null ? routing.faq() : null;
        McpChatService mcp = faq == null ? mcpChatServiceProvider.getIfAvailable() : null;
        return new PreparedAnswer(routing, mcp);
    }

    private FaqRouting route(String question) {
        FaqRoutingMetrics searched = null;
        Double topSimilarity = null;
        try {
            FaqSearchResult search = faqService.search(question);
            searched = FaqRoutingMetrics.searchOnly(search.embeddingTokens());
            List<FaqMatch> matches = search.matches();
            topSimilarity = matches.isEmpty() ? null : matches.getFirst().getSimilarity();
            FaqAnswerDecision decision = faqAnswerDecisionService.evaluate(question, matches, null);
            FaqMatch accepted = decision.status() == FaqAnswerDecisionStatus.ACCEPTED ? decision.selectedFaq() : null;
            return new FaqRouting(
                    accepted, topSimilarity, decision.score(),
                    FaqRoutingMetrics.of(search.embeddingTokens(), decision, matches));
        } catch (RuntimeException exception) {
            log.warn("FAQ routing failed. Trying LLM path. errorType={}", exception.getClass().getSimpleName());
            return new FaqRouting(null, topSimilarity, null, searched);
        }
    }

    static ErrorCode streamErrorCode(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof McpToolUnavailableException) {
                return ErrorCode.TOOL_UNAVAILABLE;
            }
            current = current.getCause();
        }
        return ErrorCode.AI_UNAVAILABLE;
    }

    record FaqRouting(FaqMatch faq, Double topSimilarity, Double decisionScore, FaqRoutingMetrics metrics) {
    }

    record PreparedAnswer(FaqRouting routing, McpChatService mcp) {

        boolean isFaq() {
            return routing != null && routing.faq() != null;
        }

        String responseType() {
            return isFaq() ? SourceItem.TYPE_FAQ : RESPONSE_TYPE_LLM;
        }

        void requireAvailable() {
            if (!isFaq() && mcp == null) {
                throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
            }
        }

        AssistantStream stream(long roomId, long memberId, String question) {
            requireAvailable();
            if (!isFaq()) {
                return mcp.stream(roomId, memberId, question);
            }

            FaqMatch faq = routing.faq();
            SourceCollector sources = new SourceCollector();
            sources.addAll(List.of(new SourceItem(
                    SourceItem.TYPE_FAQ, faq.getFaqId(), SourceItem.FAQ_SOURCE_NAME, faq.getSourceKey(),
                    faq.getTitle(), faq.getQuestion(), faq.getAnswer(), null, null, faq.getSimilarity())));
            return new AssistantStream(Flux.just(faq.getAnswer()), sources);
        }
    }
}
