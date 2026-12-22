package com.ssafy.jilpungnodong.service.decision;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerScores;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Optional;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * FAQ 판정 호출이 실패해 판정 불가로 넘어갈 때 원인을 WARN 한 줄로 남긴다.
 * 예외 객체와 메시지는 요청 주소와 응답 본문을 담을 수 있어 싣지 않고, 원인 종류와 HTTP 상태와 FAQ 식별자만 남긴다.
 * API 키, 요청 헤더, 질문 원문도 남기지 않는다.
 */
@Slf4j
final class FaqDecisionFailureLog {

    static final String KEY_MISSING = "KEY_MISSING";
    static final String HTTP_4XX = "HTTP_4XX";
    static final String HTTP_5XX = "HTTP_5XX";
    static final String TIMEOUT = "TIMEOUT";
    static final String NETWORK = "NETWORK";
    static final String INVALID_RESPONSE = "INVALID_RESPONSE";

    private FaqDecisionFailureLog() {
    }

    /** 키가 없거나 응답을 해석하지 못한 것처럼 예외 없이 실패한 경우이다. */
    static Optional<FaqAnswerScores> failed(String model, FaqMatch candidate, String cause) {
        return warn(model, candidate, cause, null);
    }

    static Optional<FaqAnswerScores> failed(String model, FaqMatch candidate, RuntimeException exception) {
        if (exception instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            return warn(model, candidate, response.getStatusCode().is4xxClientError() ? HTTP_4XX : HTTP_5XX, status);
        }
        if (exception instanceof ResourceAccessException) {
            return warn(model, candidate, isTimeout(exception) ? TIMEOUT : NETWORK, null);
        }

        return warn(model, candidate, INVALID_RESPONSE, null);
    }

    private static boolean isTimeout(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
        }

        return false;
    }

    private static Optional<FaqAnswerScores> warn(String model, FaqMatch candidate, String cause, Integer status) {
        log.warn("FAQ decision failed. Treating as undetermined. cause={}, status={}, model={}, faqId={}",
                cause, status, model, candidate.getFaqId());
        return Optional.empty();
    }
}
