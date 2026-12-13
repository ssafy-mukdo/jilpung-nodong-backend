package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.chat.ChatMessageCursorResponse;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatMessageRequest;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.CurrentMember;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/chat-rooms/{roomId}/messages")
@RequiredArgsConstructor
public class ChatMessageController {

    private final ChatMessageService chatMessageService;

    @GetMapping
    public ApiResponse<ChatMessageCursorResponse> list(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(chatMessageService.list(member.memberId(), roomId, cursor, size));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ChatMessageResponse>> createUserMessage(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId,
            @RequestBody CreateChatMessageRequest request
    ) {
        return ResponseEntity.status(201)
                .body(ApiResponse.ok(chatMessageService.createUserMessage(member.memberId(), roomId, request)));
    }
}
