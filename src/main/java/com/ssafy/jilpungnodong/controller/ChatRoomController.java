package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.chat.ChatRoomPageResponse;
import com.ssafy.jilpungnodong.dto.chat.ChatRoomResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatRoomRequest;
import com.ssafy.jilpungnodong.dto.chat.UpdateChatRoomRequest;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.CurrentMember;
import com.ssafy.jilpungnodong.service.ChatRoomService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/chat-rooms")
@RequiredArgsConstructor
public class ChatRoomController {

    private final ChatRoomService chatRoomService;

    @PostMapping
    public ResponseEntity<ApiResponse<ChatRoomResponse>> create(
            @AuthenticationPrincipal CurrentMember member,
            @Valid @RequestBody CreateChatRoomRequest request
    ) {
        return ResponseEntity.status(201)
                .body(ApiResponse.ok(chatRoomService.create(member.memberId(), request)));
    }

    @GetMapping
    public ApiResponse<ChatRoomPageResponse> list(
            @AuthenticationPrincipal CurrentMember member,
            @RequestParam(defaultValue = "0") long page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(chatRoomService.list(member.memberId(), page, size));
    }

    @GetMapping("/{roomId}")
    public ApiResponse<ChatRoomResponse> get(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId
    ) {
        return ApiResponse.ok(chatRoomService.get(member.memberId(), roomId));
    }

    @PatchMapping("/{roomId}")
    public ApiResponse<ChatRoomResponse> update(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId,
            @Valid @RequestBody UpdateChatRoomRequest request
    ) {
        return ApiResponse.ok(chatRoomService.update(member.memberId(), roomId, request));
    }

    @DeleteMapping("/{roomId}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable long roomId
    ) {
        chatRoomService.delete(member.memberId(), roomId);
        return ResponseEntity.noContent().build();
    }
}
