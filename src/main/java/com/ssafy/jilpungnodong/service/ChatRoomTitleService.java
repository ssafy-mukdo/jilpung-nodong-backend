package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.entity.ChatRoom;
import com.ssafy.jilpungnodong.mapper.ChatMessageMapper;
import com.ssafy.jilpungnodong.mapper.ChatRoomMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 방의 첫 질문에 자동 제목을 붙인다. 백그라운드 스레드에서 부르는 것을 전제로 하며, 어떤 실패도 밖으로 던지지 않는다.
 *
 * 첫 질문인지는 "이 질문보다 먼저 만들어진 사용자 메시지가 없는지"로 판단한다. 질문 수를 세는 방식과 달리 바로 뒤에
 * 다음 질문이 들어와도 결과가 달라지지 않는다. 사용자가 제목을 바꿨는지는 저장하는 순간 조건부 UPDATE 가 보장한다
 * (모델을 부르는 동안 바뀐 제목은 덮어쓰지 않는다). 사전 조회는 이미 바뀐 방에서 모델 호출을 아끼려는 것일 뿐이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatRoomTitleService {

    private final ChatRoomMapper chatRoomMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ChatRoomTitleGenerator titleGenerator;

    /** 제목을 실제로 바꿨으면 true. 첫 질문이 아니거나 제목이 이미 바뀌었거나 실패하면 false 이다. */
    public boolean assignIfFirstQuestion(Long memberId, Long roomId, Long userMessageId, String question) {
        try {
            if (userMessageId == null || chatMessageMapper.countUserMessagesBefore(roomId, userMessageId) > 0) {
                return false;
            }
            ChatRoom room = chatRoomMapper.findByIdAndMemberId(roomId, memberId);
            if (room == null || !ChatRoomService.DEFAULT_TITLE.equals(room.getTitle())) {
                return false;
            }

            String title = ChatRoomTitles.clean(titleGenerator.generate(question));
            if (title.isEmpty()) {
                title = ChatRoomTitles.fallback(question);
            }

            return chatRoomMapper.updateTitleIfDefault(roomId, memberId, title, ChatRoomService.DEFAULT_TITLE) > 0;
        } catch (RuntimeException exception) {
            log.warn("Assigning chat room title failed. roomId={}, errorType={}",
                    roomId, exception.getClass().getSimpleName());
            return false;
        }
    }
}
