package com.ssafy.jilpungnodong.service.search;

import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.ingest.SearchProperties;
import com.ssafy.jilpungnodong.mapper.ConsultationCaseMapper;

import java.util.List;

import org.springframework.stereotype.Service;

/**
 * 고용노동부 질의회시(행정해석) 검색. MCP 도구 search_rulings 가 쓴다.
 *
 * 판단: active 인 행만 검색한다(activeOnly=true). 질의회시 행이 비활성이 된 데는 제외 사유(excluded_reason)가 있으므로
 * 근거로 내세우지 않는다. FAQ 검색(CounselCaseSearchService)이 비활성 행까지 보는 것과 다르다.
 * 유사도(1 - 코사인 거리)가 search.case-similarity-threshold 보다 낮은 행은 버린다.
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
        return consultationCaseMapper.search(embedding, limit, true).stream()
                .filter(match -> match.getSimilarity() >= properties.caseSimilarityThreshold())
                .toList();
    }
}
