package com.ssafy.jilpungnodong.service.search;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.ingest.SearchProperties;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.util.List;

import org.springframework.stereotype.Service;

/**
 * 상담 문답(FAQ) 검색. MCP 도구 search_cases 가 쓴다.
 *
 * 검색 대상은 active 여부와 관계없이 모든 FAQ 행이다(activeOnly=false). search_cases 는 비활성 행도 찾도록 정했다.
 * 유사도(1 - 코사인 거리)가 search.faq-similarity-threshold 보다 낮은 행은 버린다.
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
        return faqMapper.search(embedding, limit, false).stream()
                .filter(match -> match.getSimilarity() >= properties.faqSimilarityThreshold())
                .toList();
    }
}
