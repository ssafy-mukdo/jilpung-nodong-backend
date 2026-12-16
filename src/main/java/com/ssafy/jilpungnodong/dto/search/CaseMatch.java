package com.ssafy.jilpungnodong.dto.search;

import java.time.LocalDate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 상담 사례 벡터 검색 결과 한 건. similarity 는 1 - 코사인 거리(1에 가까울수록 비슷함).
 * MyBatis 가 필드에 직접 값을 채운다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CaseMatch {

    private Long caseId;

    private String sourceName;

    private String sourceKey;

    private String title;

    private String question;

    private String answer;

    private LocalDate answeredAt;

    private String docNo;

    private boolean active;

    private double similarity;
}
