package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.util.List;

import org.springframework.stereotype.Service;

/**
 * 상담 문답(FAQ) 검색. MCP 도구 search_cases 가 쓴다.
 *
 * 판단: active 인 행만 검색한다(activeOnly=true). 비활성 FAQ 는 내용이 공식 출처와 다르거나 제도가 바뀌어 꺼 둔 것이라
 * 답변 근거로 내세우지 않는다.
 * 유사도(1 - 코사인 거리)가 search.counsel-case-similarity-threshold 이상인 행이 min(3, limit)건 이상이면 그 행만 돌려준다.
 * 그보다 적으면 search.counsel-case-similarity-floor 이상인 행을 상위에서 min(3, limit)건까지 돌려주며 0건일 수 있다
 * (SimilarityFallback).
 * 낮은 유사도 행을 구별할 수 있도록 각 행의 similarity 와 기준값(SearchToolResult.similarityThreshold)이 함께 내려간다.
 */
@Service
public class CounselCaseSearchService {

    private final QueryEmbeddingService queryEmbedding;
    private final FaqMapper faqMapper;
    private final SearchProperties properties;

    public CounselCaseSearchService(
            QueryEmbeddingService queryEmbedding,
            FaqMapper faqMapper,
            SearchProperties properties
    ) {
        this.queryEmbedding = queryEmbedding;
        this.faqMapper = faqMapper;
        this.properties = properties;
    }

    public List<FaqMatch> search(String question, int limit) {
        float[] embedding = queryEmbedding.embed(question);

        return SimilarityFallback.select(
                faqMapper.search(embedding, limit, true),
                limit,
                properties.counselCaseSimilarityThreshold(),
                properties.counselCaseSimilarityFloor(),
                FaqMatch::getSimilarity
        );
    }
}
