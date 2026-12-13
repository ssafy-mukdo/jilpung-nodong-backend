package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.chat.ChatMessagePageResponse;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.CurrentMember;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
    public ApiResponse<ChatMessagePageResponse> list(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId,
            @RequestParam(defaultValue = "0") long page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(chatMessageService.list(member.memberId(), roomId, page, size));
    }
}
