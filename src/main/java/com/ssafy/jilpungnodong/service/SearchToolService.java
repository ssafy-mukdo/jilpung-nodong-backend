package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.SearchToolResult;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.exception.SearchToolFailedException;

import java.util.List;
import java.util.function.Supplier;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.annotation.McpMeta;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * 채팅 모델이 부르는 MCP 검색 도구(/mcp). 상담 문답과 질의회시를 벡터 검색해 출처 목록으로 돌려준다.
 *
 * roomId/memberId 는 LLM 이 보는 인자가 아니다. 채팅 서버가 toolContext 로 넣은 값이 MCP _meta 로 전달되고,
 * 도구는 그 값으로 방 소유자를 확인한 뒤에만 검색한다. 확인할 수 없으면 검색(임베딩 호출 포함)을 하지 않고 오류를 던진다.
 * _meta 의 숫자는 보내는 쪽이 Long 이어도 Integer 로 도착하므로 Number 로 받는다.
 *
 * 검색어가 비면 임베딩을 부르기 전에 SearchToolFailedException 으로 거절한다. 검색 서비스가 던지는 그 밖의 런타임 예외
 * (임베딩 API, DB 오류 등)는 서버 로그에만 남기고, 모델에게는 내부 정보가 없는 일반 문구의 SearchToolFailedException 으로 돌려준다.
 */
@Slf4j
@Component
public class SearchToolService {

    static final int DEFAULT_LIMIT = 3;
    static final int MIN_LIMIT = 1;
    static final int MAX_LIMIT = 5;

    /** 모델 입력 토큰을 제한하려고 답변 본문을 자르는 길이(글자 수) */
    static final int MAX_ANSWER_CHARS = 1500;

    private static final String TRUNCATED_SUFFIX = "…(이하 생략)";

    // 모델이 읽는 문구다. 원인(SQL, 외부 API 응답 등)은 담지 않는다.
    static final String BLANK_QUERY_MESSAGE = "검색어가 비어 있습니다. 검색할 질문을 입력해야 합니다.";
    static final String SEARCH_FAILED_MESSAGE = "검색 중 오류가 발생해 결과를 가져오지 못했습니다. 잠시 후 다시 시도해 주세요.";

    private final CounselCaseSearchService counselCaseSearch;
    private final RulingSearchService rulingSearch;
    private final ChatRoomAccessService accessVerifier;
    private final SearchProperties properties;

    public SearchToolService(
            CounselCaseSearchService counselCaseSearch,
            RulingSearchService rulingSearch,
            ChatRoomAccessService accessVerifier,
            SearchProperties properties
    ) {
        this.counselCaseSearch = counselCaseSearch;
        this.rulingSearch = rulingSearch;
        this.accessVerifier = accessVerifier;
        this.properties = properties;
    }

    @McpTool(
            name = "search_cases",
            description = """
                    Searches Korean labor counseling Q&A (상담 문답 FAQ) for entries similar to the query. \
                    Use this first for practical workplace questions such as wages, dismissal, working hours, \
                    leave and severance. \
                    Returns the most similar question/answer pairs as sources. \
                    Each item has a similarity (0 to 1, higher is more similar) \
                    and the result has a similarityThreshold. \
                    An item with similarity at or above similarityThreshold meets the bar. \
                    When too few items meet it, the best remaining items that are still reasonably similar are \
                    returned as a fallback, so an item whose similarity is below similarityThreshold is only a \
                    weak candidate: use it only after checking that it really matches the user's situation. \
                    The list can be empty when nothing is similar enough; \
                    in that case also call search_rulings before answering. \
                    If every item is below similarityThreshold, also call search_rulings before answering."""
    )
    public SearchToolResult searchCases(
            @McpToolParam(description = "Natural-language question to search for, in Korean.", required = true)
            String query,
            @McpToolParam(description = "Maximum number of results, 1 to 5 (default 3).", required = false)
            Integer limit,
            McpMeta meta
    ) {
        authorize(meta);

        List<FaqMatch> matches = guarded(
                "search_cases",
                query,
                () -> counselCaseSearch.search(query, clampLimit(limit))
        );

        return new SearchToolResult(
                matches.stream().map(SearchToolService::toItem).toList(),
                properties.counselCaseSimilarityThreshold()
        );
    }

    @McpTool(
            name = "search_rulings",
            description = """
                    Searches Korean Ministry of Employment and Labor administrative interpretations (고용노동부 질의회시) \
                    for entries similar to the query. Use this when the question needs a legal interpretation or \
                    judgment of how a labor law applies. Returns the most similar rulings as sources. \
                    Each item has a similarity (0 to 1, higher is more similar) \
                    and the result has a similarityThreshold. \
                    An item with similarity at or above similarityThreshold meets the bar. \
                    When too few items meet it, the top few are still returned as a fallback, so an item whose \
                    similarity is below similarityThreshold is only a weak candidate: \
                    use it only after checking that it really matches the user's situation."""
    )
    public SearchToolResult searchRulings(
            @McpToolParam(description = "Natural-language question to search for, in Korean.", required = true)
            String query,
            @McpToolParam(description = "Maximum number of results, 1 to 5 (default 3).", required = false)
            Integer limit,
            McpMeta meta
    ) {
        authorize(meta);

        List<CaseMatch> matches = guarded("search_rulings", query, () -> rulingSearch.search(query, clampLimit(limit)));

        return new SearchToolResult(
                matches.stream().map(SearchToolService::toItem).toList(),
                properties.caseSimilarityThreshold()
        );
    }

    /** 소유자 확인을 마친 뒤에 부른다. 검색 중 던져진 예기치 않은 런타임 예외를 일반 문구로 바꾼다. */
    private static <T> List<T> guarded(String tool, String query, Supplier<List<T>> search) {
        if (query == null || query.isBlank()) {
            throw new SearchToolFailedException(BLANK_QUERY_MESSAGE);
        }

        try {
            return search.get();
        } catch (SearchToolFailedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("MCP 검색 도구가 실패했습니다. tool={}", tool, e);
            throw new SearchToolFailedException(SEARCH_FAILED_MESSAGE);
        }
    }

    /** _meta 의 roomId/memberId 가 올바른 양수이고 방 소유 관계가 맞을 때만 통과한다. */
    private void authorize(McpMeta meta) {
        if (meta == null || meta.meta() == null) {
            throw new SearchToolFailedException("채팅방 정보가 없어 검색할 수 없습니다.");
        }

        long roomId = positiveId(meta.get("roomId"), "roomId");
        long memberId = positiveId(meta.get("memberId"), "memberId");

        boolean owner;
        try {
            owner = accessVerifier.isOwner(roomId, memberId);
        } catch (RuntimeException e) {
            // 소유자 확인 중의 예기치 않은 예외도 내부 문구가 모델에게 가지 않게 일반 문구로 바꾸고, 검색은 하지 않는다.
            log.error("MCP 검색 도구의 소유자 확인이 실패했습니다. roomId={}, memberId={}", roomId, memberId, e);
            throw new SearchToolFailedException(SEARCH_FAILED_MESSAGE);
        }

        if (!owner) {
            // 로그에는 값 외의 정보를 남기지 않는다. 모델에게는 방이 있는지 여부도 알리지 않는다.
            log.warn("MCP 검색 도구가 소유자가 아닌 요청을 거부했습니다. roomId={}, memberId={}", roomId, memberId);
            throw new SearchToolFailedException("이 채팅방에 접근할 수 없어 검색할 수 없습니다.");
        }
    }

    private static long positiveId(Object value, String name) {
        if (value instanceof Number number) {
            long id = number.longValue();
            // 1.5 같은 소수는 정수로 내림해 다른 방을 가리킬 수 있으므로 받지 않는다.
            if (id > 0 && number.doubleValue() == (double) id) {
                return id;
            }
        }
        throw new SearchToolFailedException("채팅방 정보가 올바르지 않아 검색할 수 없습니다. (" + name + ")");
    }

    static int clampLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        return Math.max(MIN_LIMIT, Math.min(MAX_LIMIT, limit));
    }

    static String truncate(String text) {
        if (text == null || text.codePointCount(0, text.length()) <= MAX_ANSWER_CHARS) {
            return text;
        }

        // 서로게이트 쌍 중간에서 자르지 않도록 코드 포인트 기준으로 자른다.
        int end = text.offsetByCodePoints(0, MAX_ANSWER_CHARS);
        return text.substring(0, end) + TRUNCATED_SUFFIX;
    }

    private static SourceItem toItem(FaqMatch match) {
        return new SourceItem(
                SourceItem.TYPE_FAQ,
                match.getFaqId(),
                SourceItem.FAQ_SOURCE_NAME,
                match.getSourceKey(),
                match.getTitle(),
                match.getQuestion(),
                truncate(match.getAnswer()),
                null,
                null,
                match.getSimilarity()
        );
    }

    private static SourceItem toItem(CaseMatch match) {
        return new SourceItem(
                SourceItem.TYPE_RULING,
                match.getCaseId(),
                match.getSourceName(),
                match.getSourceKey(),
                match.getTitle(),
                match.getQuestion(),
                truncate(match.getAnswer()),
                match.getDocNo(),
                match.getAnsweredAt() == null ? null : match.getAnsweredAt().toString(),
                match.getSimilarity()
        );
    }
}
