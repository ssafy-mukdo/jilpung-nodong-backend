package com.ssafy.jilpungnodong.service.chat;

/**
 * 채팅방 소유자 확인. MCP 도구가 _meta 로 받은 roomId/memberId 가 실제 소유 관계인지 검사한다.
 * 도구 인자는 LLM 이 만들 수 있으므로, 신뢰하는 값(서버가 toolContext 로 넣은 값)이라도 도구 안에서 한 번 더 확인한다.
 */
public interface ChatRoomAccessVerifier {

    /** memberId 가 roomId 방의 소유자면 true. 확인할 수 없는 모든 경우에는 false(fail closed). */
    boolean isOwner(long roomId, long memberId);
}
