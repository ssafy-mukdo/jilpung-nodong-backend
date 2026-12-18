package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.chat.ChatMessageCursorResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatMessageRequest;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.CurrentMember;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import com.ssafy.jilpungnodong.service.ChatStreamService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/chat-rooms/{roomId}/messages")
@RequiredArgsConstructor
public class ChatMessageController {

    private final ChatMessageService chatMessageService;
    private final ChatStreamService chatStreamService;

    @GetMapping
    public ApiResponse<ChatMessageCursorResponse> list(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(chatMessageService.list(member.memberId(), roomId, cursor, size));
    }

    /**
     * 질문을 저장하고 답변을 SSE 로 내려보낸다. 스트림이 시작되기 전의 오류는 JSON 오류 응답이며, produces 를 두지 않는다
     * (Accept 가 text/event-stream 이어도 오류 JSON 이 406 으로 바뀌지 않게 한다).
     */
    @PostMapping
    public SseEmitter createMessage(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId,
            @RequestBody CreateChatMessageRequest request
    ) {
        return chatStreamService.open(member.memberId(), roomId, request);
    }
}
