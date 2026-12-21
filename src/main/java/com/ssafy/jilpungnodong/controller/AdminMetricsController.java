package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsCursorResponse;
import com.ssafy.jilpungnodong.dto.metrics.MetricsSummaryResponse;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.service.ChatMetricsQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/metrics")
@RequiredArgsConstructor
public class AdminMetricsController {

    private final ChatMetricsQueryService chatMetricsQueryService;

    @GetMapping("/summary")
    public ApiResponse<MetricsSummaryResponse> summary(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        return ApiResponse.ok(chatMetricsQueryService.summary(from, to));
    }

    @GetMapping("/requests")
    public ApiResponse<ChatMetricsCursorResponse> list(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String responseType,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(chatMetricsQueryService.list(from, to, status, responseType, cursor, size));
    }
}
