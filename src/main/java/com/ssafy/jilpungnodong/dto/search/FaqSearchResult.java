package com.ssafy.jilpungnodong.dto.search;

import java.util.List;

/**
 * FAQ 후보 검색 결과. embeddingTokens 는 질문 임베딩 호출이 보고한 토큰 수이고, 보고하지 않았으면 null 이다(0 으로 채우지 않는다).
 */
public record FaqSearchResult(List<FaqMatch> matches, Long embeddingTokens) {
}
