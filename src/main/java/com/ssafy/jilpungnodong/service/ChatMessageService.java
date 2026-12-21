package com.ssafy.jilpungnodong.service;

import java.util.List;
import java.util.Base64;
import java.time.Instant;

import com.ssafy.jilpungnodong.dto.chat.ChatMessageCursor;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageCursorResponse;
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

    private static final Instant MIN_CURSOR_TIME = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_CURSOR_TIME = Instant.parse("9999-12-31T23:59:59Z");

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
    public ChatMessageCursorResponse list(Long memberId, long roomId, String cursor, int size) {
        if (roomId <= 0 || size < 1 || size > 100 || (cursor != null && cursor.isEmpty())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        validateRoomAccess(memberId, roomId);

        ChatMessageCursor decoded = decodeCursor(cursor);
        List<ChatMessage> messages = chatMessageMapper.findBeforeCursorByRoomId(
                roomId,
                decoded == null ? null : decoded.createdAt(),
                decoded == null ? null : decoded.messageId(),
                size + 1);
        boolean hasNext = messages.size() > size;
        if (hasNext) {
            messages = messages.subList(0, size);
        }
        List<ChatMessageResponse> content = messages
                .stream()
                .map(this::toResponse)
                .toList();
        String nextCursor = hasNext ? encodeCursor(messages.get(messages.size() - 1)) : null;
        return new ChatMessageCursorResponse(content, hasNext, nextCursor);
    }

    private ChatMessageCursor decodeCursor(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            if (cursor.length() > 1024) {
                throw new IllegalArgumentException("Cursor is too long");
            }
            byte[] decoded = Base64.getUrlDecoder().decode(cursor);
            ChatMessageCursor value = objectMapper.readValue(decoded, ChatMessageCursor.class);
            if (value == null || value.createdAt() == null || value.messageId() <= 0
                    || value.createdAt().isBefore(MIN_CURSOR_TIME)
                    || !value.createdAt().isBefore(MAX_CURSOR_TIME)) {
                throw new IllegalArgumentException("Invalid cursor fields");
            }
            return value;
        } catch (JacksonException | IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private String encodeCursor(ChatMessage message) {
        try {
            byte[] encoded = objectMapper.writeValueAsBytes(
                    new ChatMessageCursor(message.getCreatedAt(), message.getMessageId()));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(encoded);
        } catch (JacksonException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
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

    public void validateRoomAccess(Long memberId, long roomId) {
        validateRoomId(roomId);
        if (chatRoomMapper.findByIdAndMemberId(roomId, memberId) == null) {
            if (chatRoomMapper.findById(roomId) == null) {
                throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN);
        }
    }

    private void touchOwnedRoom(Long memberId, long roomId) {
        if (chatRoomMapper.touchByIdAndMemberId(roomId, memberId) == 0) {
            if (chatRoomMapper.findById(roomId) == null) {
                throw new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN);
        }
    }
}
