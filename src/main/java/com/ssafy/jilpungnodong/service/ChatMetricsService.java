package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;
import com.ssafy.jilpungnodong.mapper.ChatMetricsMapper;

import java.time.Instant;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 채팅 요청별 지표(chat_metrics)를 남긴다. 지표는 부가 기능이라 어떤 실패도 호출한 쪽(채팅 스트림)으로 던지지 않는다.
 *
 * 트랜잭션으로 묶지 않는다. 문장 하나씩 자동 커밋하므로 지표 쓰기가 실패해도 이미 커밋된 답변 저장에는 영향이 없다.
 * 로그에는 요청 식별자만 남기고 질문이나 답변 내용은 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatMetricsService {

    private final ChatMetricsMapper chatMetricsMapper;

    /**
     * 요청을 접수한 시점에 RUNNING 행을 넣는다. 실패하면 로그만 남기고, 끝날 때 finish 가 행을 대신 만든다.
     * createdAt 은 접수 시각이고, finish 로 넘기는 결과에도 같은 값이 실려야 두 경로의 created_at 이 같다.
     */
    public void start(UUID requestId, long userMessageId, Instant createdAt) {
        try {
            chatMetricsMapper.insertRunning(requestId, userMessageId, createdAt);
        } catch (RuntimeException exception) {
            log.warn("Recording chat metrics start failed. requestId={}", requestId, exception);
        }
    }

    /**
     * 요청이 끝났을 때 결과를 남긴다. RUNNING 행이 있으면 갱신하고, 없으면(시작 기록이 실패했거나 지워졌으면) 끝난 행을
     * 새로 넣는다. 이미 끝난 행은 다시 덮어쓰지 않는다.
     */
    public void finish(UUID requestId, long userMessageId, ChatMetricsResult result) {
        try {
            if (chatMetricsMapper.updateResult(requestId, result) > 0) {
                return;
            }
            insertResult(requestId, userMessageId, result);
        } catch (RuntimeException exception) {
            log.warn("Recording chat metrics result failed. requestId={}, status={}",
                    requestId, result.status(), exception);
        }
    }

    /**
     * 질문 메시지가 그 사이 지워져 참조 무결성에 걸리면 user_message_id 를 NULL 로 비우고 한 번 더 시도한다.
     * 지표는 질문 메시지보다 오래 남아야 하는 기록이다.
     */
    private void insertResult(UUID requestId, long userMessageId, ChatMetricsResult result) {
        try {
            chatMetricsMapper.insertResult(requestId, userMessageId, result);
        } catch (DataIntegrityViolationException exception) {
            log.warn("Inserting chat metrics referenced a missing message, retrying without it. requestId={}",
                    requestId, exception);
            chatMetricsMapper.insertResult(requestId, null, result);
        }
    }
}
