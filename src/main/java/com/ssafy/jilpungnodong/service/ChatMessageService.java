package com.ssafy.jilpungnodong.service;

import java.util.List;

import com.ssafy.jilpungnodong.dto.chat.ChatMessagePageResponse;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatMessageRequest;
import com.ssafy.jilpungnodong.entity.ChatMessage;
import com.ssafy.jilpungnodong.entity.MessageRole;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.ChatMessageMapper;
import com.ssafy.jilpungnodong.mapper.ChatRoomMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class ChatMessageService {

    private final ChatRoomMapper chatRoomMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ObjectMapper objectMapper;

    @Transactional
    public ChatMessageResponse createUserMessage(Long memberId, long roomId, CreateChatMessageRequest request) {
        validateRoomId(roomId);
        if (request == null || request.content() == null || request.content().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        touchOwnedRoom(memberId, roomId);

        ChatMessage message = ChatMessage.createUser(roomId, request.content());
        chatMessageMapper.insert(message);
        ChatMessage saved = chatMessageMapper.findById(message.getMessageId());
        if (saved == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        return toResponse(saved);
    }

    @Transactional
    public ChatMessageResponse createAssistantMessage(
            Long memberId,
            long roomId,
            long replyToMessageId,
            String content,
            JsonNode sources
    ) {
        validateRoomId(roomId);
        if (replyToMessageId <= 0 || content == null || content.isBlank() || sources == null || !sources.isArray()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        touchOwnedRoom(memberId, roomId);

        ChatMessage replyToMessage = chatMessageMapper.findById(replyToMessageId);
        if (replyToMessage == null
                || !replyToMessage.getRoomId().equals(roomId)
                || replyToMessage.getMessageRole() != MessageRole.USER) {
            throw new BusinessException(ErrorCode.INVALID_REPLY_MESSAGE);
        }

        ChatMessage message = ChatMessage.createAssistant(roomId, replyToMessageId, content, sources.toString());
        try {
            chatMessageMapper.insert(message);
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(ErrorCode.CHAT_MESSAGE_ALREADY_ANSWERED);
        }
        ChatMessage saved = chatMessageMapper.findById(message.getMessageId());
        if (saved == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public ChatMessagePageResponse list(Long memberId, long roomId, long page, int size) {
        if (roomId <= 0 || page < 0 || size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (chatRoomMapper.findByIdAndMemberId(roomId, memberId) == null) {
            throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
        }

        final long offset;
        try {
            offset = Math.multiplyExact(page, (long) size);
        } catch (ArithmeticException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        List<ChatMessageResponse> content = chatMessageMapper.findPageByRoomId(roomId, size, offset)
                .stream()
                .map(this::toResponse)
                .toList();
        long totalElements = chatMessageMapper.countByRoomId(roomId);
        long totalPages = totalElements / size + (totalElements % size == 0 ? 0 : 1);
        return new ChatMessagePageResponse(content, page, size, totalElements, totalPages);
    }

    private ChatMessageResponse toResponse(ChatMessage message) {
        try {
            JsonNode sources = objectMapper.readTree(message.getSources());
            if (sources == null || !sources.isArray()) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR);
            }
            return ChatMessageResponse.from(message, sources);
        } catch (JacksonException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
    }

    private void validateRoomId(long roomId) {
        if (roomId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private void touchOwnedRoom(Long memberId, long roomId) {
        if (chatRoomMapper.touchByIdAndMemberId(roomId, memberId) == 0) {
            throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
        }
    }
}
