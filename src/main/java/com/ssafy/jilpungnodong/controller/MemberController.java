package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.member.CreateMemberRequest;
import com.ssafy.jilpungnodong.dto.member.DeleteMemberRequest;
import com.ssafy.jilpungnodong.dto.member.MemberResponse;
import com.ssafy.jilpungnodong.dto.member.UpdateMemberRequest;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.CurrentMember;
import com.ssafy.jilpungnodong.security.jwt.JwtProperties;
import com.ssafy.jilpungnodong.service.MemberService;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/members")
@RequiredArgsConstructor
public class MemberController {

    private final MemberService memberService;
    private final JwtProperties properties;

    @PostMapping
    public ResponseEntity<ApiResponse<MemberResponse>> create(@Valid @RequestBody CreateMemberRequest request) {
        return ResponseEntity
                .status(201)
                .body(ApiResponse.ok(memberService.create(request)));
    }

    @PatchMapping("/me")
    public ApiResponse<MemberResponse> updateMe(
            @AuthenticationPrincipal CurrentMember member,
            @Valid @RequestBody UpdateMemberRequest request
    ) {
        return ApiResponse.ok(memberService.updateMe(member.memberId(), request));
    }

    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteMe(
            @AuthenticationPrincipal CurrentMember member,
            @Valid @RequestBody DeleteMemberRequest request
    ) {
        memberService.deleteMe(member.memberId(), request);

        ResponseCookie cookie = ResponseCookie.from("refresh_token", "")
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(0)
                .build();
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .build();
    }

    @GetMapping("/me")
    public ApiResponse<MemberResponse> getMe(@AuthenticationPrincipal CurrentMember member) {
        return ApiResponse.ok(memberService.getMe(member.memberId()));
    }
}
