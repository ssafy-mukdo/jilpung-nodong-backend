package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.ChatRoomResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatRoomRequest;
import com.ssafy.jilpungnodong.entity.ChatRoom;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.ChatRoomMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChatRoomService {

    private static final int MAX_TITLE_LENGTH = 100;

    private final ChatRoomMapper chatRoomMapper;

    @Transactional
    public ChatRoomResponse create(Long memberId, CreateChatRoomRequest request) {
        String title = request.title() == null ? null : request.title().strip();
        if (title == null || title.isEmpty() || title.length() > MAX_TITLE_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        ChatRoom chatRoom = ChatRoom.create(memberId, title);
        chatRoomMapper.insert(chatRoom);
        ChatRoom created = chatRoomMapper.findById(chatRoom.getRoomId());
        if (created == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        return ChatRoomResponse.from(created);
    }
}
