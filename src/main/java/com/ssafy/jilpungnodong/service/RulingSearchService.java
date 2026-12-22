package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.mapper.ConsultationCaseMapper;

import java.util.List;

import org.springframework.stereotype.Service;

/**
 * 고용노동부 질의회시(행정해석) 검색. MCP 도구 search_rulings 가 쓴다.
 *
 * 판단: active 인 행만 검색한다(activeOnly=true). 질의회시 행이 비활성이 된 데는 제외 사유(excluded_reason)가 있으므로
 * 근거로 내세우지 않는다. FAQ 검색(CounselCaseSearchService)도 같은 기준이다.
 * 유사도(1 - 코사인 거리)가 search.case-similarity-threshold 이상인 행이 min(3, limit)건 이상이면 그 행만 돌려준다.
 * 그보다 적으면 기준과 무관하게 상위 min(3, limit)건을 돌려주고 결과를 비우지 않는다(SimilarityFallback).
 * search_cases 와 달리 바닥(floor)이 없다.
 * 낮은 유사도 행을 구별할 수 있도록 각 행의 similarity 와 기준값(SearchToolResult.similarityThreshold)이 함께 내려간다.
 */
@Service
public class RulingSearchService {

    private final QueryEmbeddingService queryEmbedding;
    private final ConsultationCaseMapper consultationCaseMapper;
    private final SearchProperties properties;

    public RulingSearchService(
            QueryEmbeddingService queryEmbedding,
            ConsultationCaseMapper consultationCaseMapper,
            SearchProperties properties
    ) {
        this.queryEmbedding = queryEmbedding;
        this.consultationCaseMapper = consultationCaseMapper;
        this.properties = properties;
    }

    public List<CaseMatch> search(String question, int limit) {
        float[] embedding = queryEmbedding.embed(question);

        return SimilarityFallback.select(
                consultationCaseMapper.search(embedding, limit, true),
                limit,
                properties.caseSimilarityThreshold(),
                SimilarityFallback.NO_FLOOR,
                CaseMatch::getSimilarity
        );
    }
}
