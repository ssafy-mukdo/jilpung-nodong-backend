package com.ssafy.jilpungnodong.dto.search;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * FAQ 벡터 검색 결과 한 건. similarity 는 1 - 코사인 거리(1에 가까울수록 비슷함).
 * MyBatis 가 필드에 직접 값을 채운다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FaqMatch {

    private Long faqId;

    private String sourceKey;

    private String category;

    private String title;

    private String question;

    private String answer;

    private String sourceUrl;

    private boolean active;

    private double similarity;
}
