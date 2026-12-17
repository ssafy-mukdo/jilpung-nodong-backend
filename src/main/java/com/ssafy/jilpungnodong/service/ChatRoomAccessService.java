package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.mapper.McpChatRoomAccessMapper;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * 채팅방 소유자 확인. MCP 도구가 _meta 로 받은 roomId/memberId 가 실제 소유 관계인지 검사한다.
 * 도구 인자는 LLM 이 만들 수 있으므로, 신뢰하는 값(서버가 toolContext 로 넣은 값)이라도 도구 안에서 한 번 더 확인한다.
 *
 * 이 브랜치에는 chat_room 테이블이 없다(미병합 feat/chat 에 있다). 그래서 조회가 실패하면(테이블 없음, 연결 오류 등)
 * 소유자로 인정하지 않고 false 를 돌려준다(fail closed). feat/chat 병합 뒤에는 이 클래스와 McpChatRoomAccessMapper 를
 * 지우고 ChatRoomMapper.findByIdAndMemberId 를 쓰는 구현으로 바꾼다.
 */
@Slf4j
@Component
public class ChatRoomAccessService {

    private final McpChatRoomAccessMapper mapper;

    public ChatRoomAccessService(McpChatRoomAccessMapper mapper) {
        this.mapper = mapper;
    }

    /** 확인할 수 없는 모든 경우에는 false(fail closed). */
    public boolean isOwner(long roomId, long memberId) {
        try {
            return mapper.isOwner(roomId, memberId);
        } catch (DataAccessException e) {
            // 소유자가 아니라는 판정이 아니라, 소유자 확인 자체가 실패한 경우다. 장애로 눈에 띄게 ERROR 로 남긴다.
            // feat/chat 병합 전에는 chat_room 테이블이 없어 항상 여기로 온다. 메시지에는 SQL 이나 접속 정보가 섞일 수 있어 예외 종류만 남긴다.
            log.error(
                    "채팅방 소유자 확인 자체가 실패해 접근을 거부합니다(소유자가 아니라는 판정이 아님). "
                            + "chat_room 테이블이 없거나(feat/chat 병합 전) DB 연결 문제일 수 있습니다. roomId={}, memberId={}, 원인={}",
                    roomId,
                    memberId,
                    e.getClass().getSimpleName()
            );

            return false;
        }
    }
}
