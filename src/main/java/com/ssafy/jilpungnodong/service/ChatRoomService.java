package com.ssafy.jilpungnodong.service;

import java.util.List;

import com.ssafy.jilpungnodong.dto.chat.ChatRoomPageResponse;
import com.ssafy.jilpungnodong.dto.chat.ChatRoomResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatRoomRequest;
import com.ssafy.jilpungnodong.dto.chat.UpdateChatRoomRequest;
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
        String title = normalizeTitle(request.title());

        ChatRoom chatRoom = ChatRoom.create(memberId, title);
        chatRoomMapper.insert(chatRoom);

        ChatRoom created = chatRoomMapper.findById(chatRoom.getRoomId());
        if (created == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        return ChatRoomResponse.from(created);
    }

    @Transactional
    public ChatRoomResponse update(Long memberId, long roomId, UpdateChatRoomRequest request) {
        if (roomId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        String title = normalizeTitle(request.title());
        int updatedRows = chatRoomMapper.updateTitle(roomId, memberId, title);
        if (updatedRows == 0) {
            if (chatRoomMapper.findById(roomId) == null) {
                throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN);
        }

        ChatRoom updated = chatRoomMapper.findByIdAndMemberId(roomId, memberId);
        if (updated == null) {
            if (chatRoomMapper.findById(roomId) == null) {
                throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN);
        }
        return ChatRoomResponse.from(updated);
    }

    @Transactional
    public void delete(Long memberId, long roomId) {
        if (roomId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (chatRoomMapper.deleteByIdAndMemberId(roomId, memberId) == 0) {
            if (chatRoomMapper.findById(roomId) == null) {
                throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN);
        }
    }

    @Transactional(readOnly = true)
    public ChatRoomPageResponse list(Long memberId, long page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        final long offset;
        try {
            offset = Math.multiplyExact(page, (long) size);
        } catch (ArithmeticException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        List<ChatRoomResponse> content = chatRoomMapper.findPageByMemberId(memberId, size, offset)
                .stream()
                .map(ChatRoomResponse::from)
                .toList();
        long totalElements = chatRoomMapper.countByMemberId(memberId);
        long totalPages = totalElements / size + (totalElements % size == 0 ? 0 : 1);
        return new ChatRoomPageResponse(content, page, size, totalElements, totalPages);
    }

    @Transactional(readOnly = true)
    public ChatRoomResponse get(Long memberId, long roomId) {
        if (roomId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        ChatRoom chatRoom = chatRoomMapper.findByIdAndMemberId(roomId, memberId);
        if (chatRoom == null) {
            if (chatRoomMapper.findById(roomId) == null) {
                throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN);
        }
        return ChatRoomResponse.from(chatRoom);
    }

    private String normalizeTitle(String title) {
        String normalized = title == null ? null : title.strip();
        if (normalized == null || normalized.isEmpty() || normalized.length() > MAX_TITLE_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        return normalized;
    }
}
