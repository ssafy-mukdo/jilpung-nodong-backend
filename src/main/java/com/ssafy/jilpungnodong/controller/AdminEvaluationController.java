package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.evaluation.EvaluationCompareRequest;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationDetail;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationPage;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.CurrentMember;
import com.ssafy.jilpungnodong.service.AdminEvaluationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/evaluations")
@RequiredArgsConstructor
public class AdminEvaluationController {

    private final AdminEvaluationService service;

    @PostMapping("/compare")
    public ApiResponse<EvaluationDetail> compare(
            @AuthenticationPrincipal CurrentMember member,
            @Valid @RequestBody EvaluationCompareRequest request
    ) {
        return ApiResponse.ok(service.compare(member.memberId(), request));
    }

    @GetMapping
    public ApiResponse<EvaluationPage> list(
            @AuthenticationPrincipal CurrentMember member,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(service.list(member.memberId(), cursor, size));
    }

    @GetMapping("/{evaluationId}")
    public ApiResponse<EvaluationDetail> detail(
            @AuthenticationPrincipal CurrentMember member,
            @PathVariable UUID evaluationId
    ) {
        return ApiResponse.ok(service.detail(member.memberId(), evaluationId));
    }
}
