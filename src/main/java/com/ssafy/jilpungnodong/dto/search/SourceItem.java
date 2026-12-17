package com.ssafy.jilpungnodong.dto.search;

/**
 * MCP 검색 도구가 돌려주는 출처 한 건. 모델에게 근거로 보여 주고, 화면에는 출처 목록으로 내려보낸다.
 * type 은 "FAQ"(상담 문답) 또는 "RULING"(질의회시), id 는 각각 faqId, caseId 이다.
 * sourceName 은 DB 의 source_name 을 그대로 쓰고(질의회시), FAQ 는 상수 "faq" 로 채운다.
 * answeredAt 은 ISO 날짜(yyyy-MM-dd) 문자열이며 없으면 null 이다. similarity 는 1 - 코사인 거리이다.
 */
public record SourceItem(
        String type,
        Long id,
        String sourceName,
        String sourceKey,
        String title,
        String question,
        String answer,
        String docNo,
        String answeredAt,
        double similarity
) {

    public static final String TYPE_FAQ = "FAQ";
    public static final String TYPE_RULING = "RULING";

    /** FAQ 행은 source_name 컬럼이 없어 이 상수를 쓴다. */
    public static final String FAQ_SOURCE_NAME = "faq";
}
