package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.SearchToolResult;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.exception.SearchToolFailedException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.annotation.McpMeta;

import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.faq;
import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.ruling;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SearchToolServiceTest {

    private final CounselCaseSearchService counselCaseSearch = mock(CounselCaseSearchService.class);
    private final RulingSearchService rulingSearch = mock(RulingSearchService.class);
    private final ChatRoomAccessService accessVerifier = mock(ChatRoomAccessService.class);
    // 세 값을 서로 다르게 둔다. 도구 결과의 similarityThreshold 가 도구마다 맞는 값인지 가리기 위해서다.
    private final SearchProperties properties = new SearchProperties(0.81, 0.62, 0.73, 0.60);
    private final SearchToolService tools =
            new SearchToolService(counselCaseSearch, rulingSearch, accessVerifier, properties);

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void captureLogs() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(SearchToolService.class)).addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        ((Logger) LoggerFactory.getLogger(SearchToolService.class)).detachAppender(logs);
    }

    private static McpMeta meta(Object roomId, Object memberId) {
        Map<String, Object> map = new HashMap<>();
        map.put("roomId", roomId);
        map.put("memberId", memberId);

        return new McpMeta(map);
    }

    @Test
    @DisplayName("search_cases: 소유자가 맞으면 FAQ 출처를 돌려준다(문서번호와 답변일은 없다)")
    void searchCasesReturnsFaqItems() {
        when(accessVerifier.isOwner(101L, 7L)).thenReturn(true);
        when(counselCaseSearch.search("연차", 3)).thenReturn(List.of(faq(1L, "연차 수당", "답변", 0.9)));

        SearchToolResult result = tools.searchCases("연차", null, meta(101L, 7L));

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.type()).isEqualTo(SourceItem.TYPE_FAQ);
            assertThat(item.id()).isEqualTo(1L);
            assertThat(item.sourceName()).isEqualTo(SourceItem.FAQ_SOURCE_NAME);
            assertThat(item.sourceKey()).isEqualTo("faq-1");
            assertThat(item.answer()).isEqualTo("답변");
            assertThat(item.docNo()).isNull();
            assertThat(item.answeredAt()).isNull();
            assertThat(item.similarity()).isEqualTo(0.9);
        });
    }

    @Test
    @DisplayName("search_rulings: 질의회시 출처 이름, 문서번호, 답변일(ISO)을 그대로 담는다")
    void searchRulingsReturnsRulingItems() {
        when(accessVerifier.isOwner(5L, 9L)).thenReturn(true);
        when(rulingSearch.search("해고", 3)).thenReturn(List.of(ruling(30L, "해고 예고", "답변", 0.7)));

        SearchToolResult result = tools.searchRulings("해고", null, meta(5L, 9L));

        assertThat(result.items()).singleElement().satisfies(item -> {
            assertThat(item.type()).isEqualTo(SourceItem.TYPE_RULING);
            assertThat(item.sourceName()).isEqualTo("moel-labor-portal-ruling");
            assertThat(item.docNo()).isEqualTo("근로기준정책과-30");
            assertThat(item.answeredAt()).isEqualTo("2024-03-15");
        });
    }

    @Test
    @DisplayName("search_cases 결과에는 search.counsel-case-similarity-threshold 가 similarityThreshold 로 실린다")
    void searchCasesCarriesCounselCaseThreshold() {
        when(accessVerifier.isOwner(101L, 7L)).thenReturn(true);
        when(counselCaseSearch.search("연차", 3)).thenReturn(List.of(faq(1L, "연차 수당", "답변", 0.5)));

        SearchToolResult result = tools.searchCases("연차", null, meta(101L, 7L));

        assertThat(result.similarityThreshold()).isEqualTo(0.73);
        // 기준 미만인 항목도 similarity 를 그대로 싣는다. 모델이 약한 후보를 가려낼 근거다.
        assertThat(result.items()).singleElement().satisfies(item -> assertThat(item.similarity()).isEqualTo(0.5));
    }

    @Test
    @DisplayName("search_rulings 결과에는 search.case-similarity-threshold 가 similarityThreshold 로 실린다")
    void searchRulingsCarriesCaseThreshold() {
        when(accessVerifier.isOwner(5L, 9L)).thenReturn(true);
        when(rulingSearch.search("해고", 3)).thenReturn(List.of(ruling(30L, "해고 예고", "답변", 0.7)));

        SearchToolResult result = tools.searchRulings("해고", null, meta(5L, 9L));

        assertThat(result.similarityThreshold()).isEqualTo(0.62);
    }

    @Test
    @DisplayName("검색 결과가 0건이어도 similarityThreshold 는 실린다")
    void emptyResultStillCarriesThreshold() {
        when(accessVerifier.isOwner(1L, 2L)).thenReturn(true);
        when(counselCaseSearch.search("연차", 3)).thenReturn(List.of());
        when(rulingSearch.search("연차", 3)).thenReturn(List.of());

        assertThat(tools.searchCases("연차", null, meta(1L, 2L)).similarityThreshold()).isEqualTo(0.73);
        assertThat(tools.searchRulings("연차", null, meta(1L, 2L)).similarityThreshold()).isEqualTo(0.62);
    }

    @Test
    @DisplayName("_meta 숫자가 Integer 로 도착해도 받아 준다")
    void acceptsIntegerMeta() {
        when(accessVerifier.isOwner(101L, 7L)).thenReturn(true);
        when(counselCaseSearch.search("연차", 3)).thenReturn(List.of());

        assertThat(tools.searchCases("연차", null, meta(101, 7)).items()).isEmpty();
        verify(accessVerifier).isOwner(101L, 7L);
    }

    @Test
    @DisplayName("소유자가 아니면 오류를 던지고 검색(임베딩 포함)은 하지 않는다")
    void notOwnerDoesNotSearch() {
        when(accessVerifier.isOwner(101L, 8L)).thenReturn(false);

        assertThatThrownBy(() -> tools.searchCases("연차", 3, meta(101L, 8L)))
                .isInstanceOf(SearchToolFailedException.class)
                .hasMessage("이 채팅방에 접근할 수 없어 검색할 수 없습니다.");
        assertThatThrownBy(() -> tools.searchRulings("연차", 3, meta(101L, 8L)))
                .isInstanceOf(SearchToolFailedException.class);

        verifyNoInteractions(counselCaseSearch, rulingSearch);
    }

    @Test
    @DisplayName("_meta 가 없으면 소유자 확인도 검색도 하지 않고 오류를 던진다")
    void missingMeta() {
        assertThatThrownBy(() -> tools.searchCases("연차", 3, null))
                .isInstanceOf(SearchToolFailedException.class)
                .hasMessage("채팅방 정보가 없어 검색할 수 없습니다.");
        assertThatThrownBy(() -> tools.searchCases("연차", 3, new McpMeta(null)))
                .isInstanceOf(SearchToolFailedException.class);

        verify(accessVerifier, never()).isOwner(anyLong(), anyLong());
        verifyNoInteractions(counselCaseSearch);
    }

    @Test
    @DisplayName("roomId/memberId 가 없거나 숫자가 아니거나 양수가 아니거나 소수면 거부한다")
    void invalidIds() {
        List<McpMeta> invalid = List.of(
                new McpMeta(Map.of()),
                new McpMeta(Map.of("roomId", 1L)),
                new McpMeta(Map.of("memberId", 1L)),
                meta("1", 2L),
                meta(1L, "2"),
                meta(0L, 2L),
                meta(1L, -3L),
                meta(1.5, 2L),
                meta(1L, 2.5f),
                meta(null, 2L)
        );

        for (McpMeta m : invalid) {
            assertThatThrownBy(() -> tools.searchCases("연차", 3, m))
                    .as("meta=%s", m)
                    .isInstanceOf(SearchToolFailedException.class);
        }
        verify(accessVerifier, never()).isOwner(anyLong(), anyLong());
        verifyNoInteractions(counselCaseSearch);
    }

    @Test
    @DisplayName("limit 은 기본 3, 범위 1~5 로 보정한다")
    void clampsLimit() {
        assertThat(SearchToolService.clampLimit(null)).isEqualTo(3);
        assertThat(SearchToolService.clampLimit(0)).isEqualTo(1);
        assertThat(SearchToolService.clampLimit(-10)).isEqualTo(1);
        assertThat(SearchToolService.clampLimit(1)).isEqualTo(1);
        assertThat(SearchToolService.clampLimit(5)).isEqualTo(5);
        assertThat(SearchToolService.clampLimit(99)).isEqualTo(5);
    }

    @Test
    @DisplayName("도구 호출에서 보정된 limit 으로 검색한다")
    void searchUsesClampedLimit() {
        when(accessVerifier.isOwner(1L, 2L)).thenReturn(true);
        when(counselCaseSearch.search(anyString(), anyInt())).thenReturn(List.of());

        tools.searchCases("연차", 100, meta(1L, 2L));

        verify(counselCaseSearch).search("연차", 5);
    }

    @Test
    @DisplayName("검색어가 null 이거나 공백뿐이면 검색 서비스를 부르지 않고 \"검색어가 비어 있습니다\" 오류를 던진다")
    void blankQueryIsRejectedClearly() {
        when(accessVerifier.isOwner(1L, 2L)).thenReturn(true);

        for (String query : new String[] {null, "", "   ", "\t\n"}) {
            assertThatThrownBy(() -> tools.searchCases(query, 3, meta(1L, 2L)))
                    .as("searchCases query=%s", query)
                    .isInstanceOf(SearchToolFailedException.class)
                    .hasMessage(SearchToolService.BLANK_QUERY_MESSAGE)
                    .hasMessageContaining("검색어가 비어 있습니다");
            assertThatThrownBy(() -> tools.searchRulings(query, 3, meta(1L, 2L)))
                    .as("searchRulings query=%s", query)
                    .isInstanceOf(SearchToolFailedException.class)
                    .hasMessage(SearchToolService.BLANK_QUERY_MESSAGE);
        }

        verifyNoInteractions(counselCaseSearch, rulingSearch);
    }

    @Test
    @DisplayName("빈 검색어라도 소유자 확인이 먼저다: 소유자가 아니면 검색어 오류가 아니라 접근 거부를 돌려준다")
    void authorizationComesBeforeQueryValidation() {
        when(accessVerifier.isOwner(1L, 9L)).thenReturn(false);

        assertThatThrownBy(() -> tools.searchCases("  ", 3, meta(1L, 9L)))
                .isInstanceOf(SearchToolFailedException.class)
                .hasMessage("이 채팅방에 접근할 수 없어 검색할 수 없습니다.");
    }

    @Test
    @DisplayName("검색 서비스가 던진 런타임 예외는 원인을 숨긴 일반 문구의 SearchToolFailedException 으로 바꾸고 ERROR 로그를 남긴다")
    void serviceFailureBecomesGenericToolError() {
        when(accessVerifier.isOwner(1L, 2L)).thenReturn(true);
        when(counselCaseSearch.search("연차", 3))
                .thenThrow(
                        new IllegalStateException("embedding api key sk-secret rejected by https://api.example.com")
                );
        when(rulingSearch.search("연차", 3))
                .thenThrow(new IllegalArgumentException("jdbc:postgresql://db.internal:5432 refused"));

        assertThatThrownBy(() -> tools.searchCases("연차", null, meta(1L, 2L)))
                .isInstanceOf(SearchToolFailedException.class)
                .hasMessage(SearchToolService.SEARCH_FAILED_MESSAGE)
                .hasMessageNotContainingAny("sk-secret", "api.example.com");
        assertThatThrownBy(() -> tools.searchRulings("연차", null, meta(1L, 2L)))
                .isInstanceOf(SearchToolFailedException.class)
                .hasMessage(SearchToolService.SEARCH_FAILED_MESSAGE)
                .hasMessageNotContaining("db.internal");

        assertThat(logs.list).filteredOn(e -> e.getLevel() == Level.ERROR).hasSize(2)
                .allSatisfy(e -> assertThat(e.getThrowableProxy()).isNotNull());
    }

    @Test
    @DisplayName("소유자 확인이 던진 런타임 예외도 일반 문구로 바꾸고 검색은 하지 않는다")
    void verifierFailureBecomesGenericToolErrorWithoutSearching() {
        when(accessVerifier.isOwner(1L, 2L))
                .thenThrow(new IllegalStateException("mapper binding com.internal.Mapper broken"));

        assertThatThrownBy(() -> tools.searchCases("연차", null, meta(1L, 2L)))
                .isInstanceOf(SearchToolFailedException.class)
                .hasMessage(SearchToolService.SEARCH_FAILED_MESSAGE)
                .hasMessageNotContaining("com.internal");
        verifyNoInteractions(counselCaseSearch, rulingSearch);
    }

    @Test
    @DisplayName("검색 서비스가 던진 SearchToolFailedException 은 문구를 바꾸지 않고 그대로 전달한다")
    void searchToolExceptionPassesThrough() {
        when(accessVerifier.isOwner(1L, 2L)).thenReturn(true);
        SearchToolFailedException original = new SearchToolFailedException("직접 만든 안내");
        when(counselCaseSearch.search("연차", 3)).thenThrow(original);

        assertThatThrownBy(() -> tools.searchCases("연차", null, meta(1L, 2L))).isSameAs(original);
        assertThat(logs.list).filteredOn(e -> e.getLevel() == Level.ERROR).isEmpty();
    }

    @Test
    @DisplayName("답변이 1500자를 넘으면 잘라 안내 문구를 붙이고, 이하이면 그대로 둔다")
    void truncatesLongAnswer() {
        String exact = "가".repeat(SearchToolService.MAX_ANSWER_CHARS);
        String longer = exact + "나";

        assertThat(SearchToolService.truncate(exact)).isEqualTo(exact);
        assertThat(SearchToolService.truncate(longer)).isEqualTo(exact + "…(이하 생략)");
        assertThat(SearchToolService.truncate(null)).isNull();
    }

    @Test
    @DisplayName("서로게이트 쌍 한가운데에서 자르지 않는다")
    void truncateKeepsSurrogatePairs() {
        String emoji = "😀"; // 한 글자(코드 포인트)로 센다
        String text = emoji.repeat(SearchToolService.MAX_ANSWER_CHARS + 1);

        String cut = SearchToolService.truncate(text);

        assertThat(cut).isEqualTo(emoji.repeat(SearchToolService.MAX_ANSWER_CHARS) + "…(이하 생략)");
    }
}
