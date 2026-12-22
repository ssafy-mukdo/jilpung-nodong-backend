package com.ssafy.jilpungnodong.service.decision;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.mapper.FaqMapper;
import com.ssafy.jilpungnodong.service.FaqAnswerDecisionService;
import com.ssafy.jilpungnodong.service.FaqService;
import com.ssafy.jilpungnodong.support.EmbeddingFixtures;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.boot.convert.ApplicationConversionService;

import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiFaqAnswerDecisionTest {

    private static final String QUESTION = "육아휴직 급여 신청 기한이 언제인가요?";
    private static final String CONTEXT = "육아휴직이 지난달에 끝났어요.";

    private final JsonMapper objectMapper = new JsonMapper();
    private MockRestServiceServer server;
    private FaqAnswerDecisionService service;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        service = new FaqAnswerDecisionService(
                new GeminiFaqAnswerDecisionClient(builder.build(), objectMapper, "test-key"), 0.9, 0.1, -1.0);
    }

    @Test
    void searchesThenSkipsIncompleteFaqAndReturnsFirstAcceptedCandidate() {
        FaqMatch incomplete = faq("어디서 신청하나요?", "온라인에서 신청합니다.");
        FaqMatch accepted = faq("언제까지 신청하나요?", "육아휴직 종료 후 12개월 이내입니다.");
        EmbeddingModel embedding = mock(EmbeddingModel.class);
        FaqMapper mapper = mock(FaqMapper.class);
        float[] vector = new float[1536];
        vector[0] = 1;
        when(embedding.embedForResponse(List.of(QUESTION))).thenReturn(EmbeddingFixtures.response(vector, 14));
        when(mapper.search(vector, 3, true)).thenReturn(List.of(incomplete, accepted));
        FaqService search = new FaqService(embedding, mapper, 3, 0.52);

        expectScores(0.98, 0.02, 110);
        expectScores(0.90, 0.96, 132);
        FaqSearchResult found = search.search(QUESTION);
        FaqAnswerDecision decision = service.evaluate(QUESTION, found.matches(), CONTEXT);

        server.verify();
        assertThat(found.embeddingTokens()).isEqualTo(14L);
        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.ACCEPTED);
        assertThat(decision.selectedFaq()).isSameAs(accepted);
        assertThat(decision.selectedScores().sameTarget()).isEqualTo(0.90);
        assertThat(decision.model()).isEqualTo("gemini-decision-1");
        assertThat(decision.latencyMillis()).isNotNegative();
        assertThat(decision.totalTokens()).isEqualTo(242L);
        assertThat(decision.score()).isEqualTo(0.90);
        assertThat(decision.calls()).isEqualTo(2);
    }

    @Test
    void rejectsWhenAllCandidatesFailOneCriterion() {
        expectScores(0.1, 0.95, 100);
        expectScores(0.95, 0.09, 100);

        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(faq("다른 대상", "답"), faq("같은 대상", "답")), CONTEXT);

        server.verify();
        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.REJECTED);
        assertThat(decision.selectedFaq()).isNull();
        // 채택된 후보가 없으면 점수를 받은 후보 중 가장 높은 점수(후보마다 두 점수 중 낮은 쪽)를 남긴다.
        assertThat(decision.score()).isEqualTo(0.1);
        assertThat(decision.calls()).isEqualTo(2);
        assertThat(decision.totalTokens()).isEqualTo(200L);
    }

    @Test
    void uncertainScoreReturnsUndetermined() {
        expectScores(0.8, 0.95, 100);
        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(faq("질문", "답")), CONTEXT);

        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.UNDETERMINED);
        assertThat(decision.score()).isEqualTo(0.8);
        assertThat(decision.calls()).isEqualTo(1);
        server.verify();
    }

    @Test
    void failedOrMalformedResponseReturnsUndetermined() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT)).andRespond(withServerError());
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andRespond(withSuccess("{\"answers\":{}}", MediaType.APPLICATION_JSON));

        List<FaqMatch> candidates = List.of(faq("질문", "답"));
        FaqAnswerDecision serverError = service.evaluate(QUESTION, candidates, null);
        FaqAnswerDecision malformed = service.evaluate(QUESTION, candidates, null);

        assertThat(serverError.status()).isEqualTo(FaqAnswerDecisionStatus.UNDETERMINED);
        assertThat(malformed.status()).isEqualTo(FaqAnswerDecisionStatus.UNDETERMINED);
        // 응답을 받지 못한 호출도 호출 수에는 잡히고, 점수와 토큰은 알 수 없어 null 이다.
        assertThat(List.of(serverError, malformed)).allSatisfy(decision -> {
            assertThat(decision.calls()).isEqualTo(1);
            assertThat(decision.score()).isNull();
            assertThat(decision.totalTokens()).isNull();
        });
        server.verify();
    }

    @Test
    void failedCallAfterAnsweredCandidateKeepsBestScoreAndLeavesTokensUnknown() {
        expectScores(0.5, 0.6, 100);
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT)).andRespond(withServerError());

        FaqAnswerDecision decision =
                service.evaluate(QUESTION, List.of(faq("질문1", "답1"), faq("질문2", "답2")), CONTEXT);

        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.UNDETERMINED);
        assertThat(decision.calls()).isEqualTo(2);
        assertThat(decision.score()).isEqualTo(0.5);
        assertThat(decision.totalTokens()).isNull();
        server.verify();
    }

    @Test
    void emptyCandidatesSkipModel() {
        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(), null);

        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.REJECTED);
        assertThat(decision.model()).isNull();
        assertThat(decision.calls()).isZero();
        assertThat(decision.score()).isNull();
        server.verify();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("previousSearchCases")
    void evaluatesOriginalQuestionWithPreviouslyRetrievedFaqs(SearchCase searchCase) {
        EmbeddingModel embedding = mock(EmbeddingModel.class);
        FaqMapper mapper = mock(FaqMapper.class);
        float[] vector = new float[1536];
        vector[0] = 1;
        when(embedding.embedForResponse(List.of(searchCase.question())))
                .thenReturn(EmbeddingFixtures.response(vector, null));
        List<FaqMatch> hits = searchCase.hits().stream().map(FaqHit::toMatch).toList();
        when(mapper.search(vector, 3, true)).thenReturn(hits);
        FaqService search = new FaqService(embedding, mapper, 3, 0.52);

        List<FaqMatch> candidates = search.search(searchCase.question()).matches();
        assertThat(candidates).extracting(FaqMatch::getSourceKey)
                .containsExactlyElementsOf(searchCase.expectedCandidates());
        for (FaqMatch candidate : candidates) {
            boolean accepted = candidate.getSourceKey().equals(searchCase.expectedSelected());
            expectOriginalFaq(searchCase.question(), candidate, accepted);
            if (accepted) {
                break;
            }
        }

        FaqAnswerDecision decision = service.evaluate(searchCase.question(), candidates, null);

        server.verify();
        if (searchCase.expectedSelected() == null) {
            assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.REJECTED);
            assertThat(decision.selectedFaq()).isNull();
        } else {
            assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.ACCEPTED);
            assertThat(decision.selectedFaq().getSourceKey()).isEqualTo(searchCase.expectedSelected());
        }
    }

    private void expectOriginalFaq(String question, FaqMatch candidate, boolean accepted) {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andExpect(request -> {
                    var mockRequest = (MockClientHttpRequest) request;
                    JsonNode requestBody = objectMapper.readTree(mockRequest.getBodyAsString());
                    JsonNode input = objectMapper.readTree(requestBody.path("input").asString());
                    assertThat(input.path("user_question").asString()).isEqualTo(question);
                    assertThat(input.path("faq_question").asString()).isEqualTo(candidate.getQuestion());
                    assertThat(input.path("faq_answer").asString()).isEqualTo(candidate.getAnswer());
                })
                .andRespond(withSuccess("""
                        {"answers":{
                            "same_target":{"noul":%s},
                            "answer_contains_required_information":{"noul":%s}
                        }}
                        """.formatted(accepted ? 0.98 : 0.02, accepted ? 0.96 : 0.03), MediaType.APPLICATION_JSON));
    }

    private static List<SearchCase> previousSearchCases() throws java.io.IOException {
        try (var input = GeminiFaqAnswerDecisionTest.class.getResourceAsStream("/faq/faq-search-decision-cases.json")) {
            return new JsonMapper().readValue(input, new TypeReference<List<SearchCase>>() {});
        }
    }

    private record SearchCase(String question, List<FaqHit> hits, List<String> expectedCandidates,
                              String expectedSelected) {

        @Override
        public String toString() {
            return question;
        }
    }

    private record FaqHit(String sourceKey, double similarity, String question, String answer) {

        FaqMatch toMatch() {
            FaqMatch candidate = mock(FaqMatch.class);
            when(candidate.getSourceKey()).thenReturn(sourceKey);
            when(candidate.getSimilarity()).thenReturn(similarity);
            when(candidate.getQuestion()).thenReturn(question);
            when(candidate.getAnswer()).thenReturn(answer);
            return candidate;
        }
    }

    @Test
    void springWiresDecisionServiceWithoutGeminiKey() {
        new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(
                        ApplicationConversionService.getSharedInstance()))

                .withUserConfiguration(GeminiFaqAnswerDecisionClient.class, FaqAnswerDecisionService.class)
                .withBean(ObjectMapper.class, JsonMapper::new)
                .withPropertyValues("faq.decision.gemini.api-key=")
                .run(context -> {
                    assertThat(context).hasSingleBean(FaqAnswerDecisionService.class);
                    FaqAnswerDecision decision = context.getBean(FaqAnswerDecisionService.class)
                            .evaluate(QUESTION, List.of(faq("질문", "답")), null);
                    assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.UNDETERMINED);
                });
    }

    @Test
    void jevSendsTheSameTwoCriteriaAndReadsScoresAndUsage() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer jevServer = MockRestServiceServer.bindTo(builder).build();
        var client = new JevFaqAnswerDecisionClient(builder.build(), objectMapper, "test-key", "jev-1.16.0");
        jevServer.expect(requestTo(JevFaqAnswerDecisionClient.ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(request -> {
                    var mockRequest = (MockClientHttpRequest) request;
                    JsonNode body = objectMapper.readTree(mockRequest.getBodyAsString());
                    assertThat(body.path("model").asString()).isEqualTo("jev-1.16.0");
                    JsonNode state = objectMapper.readTree(body.path("state").asString());
                    assertThat(state.path("user_question").asString()).isEqualTo(QUESTION);
                    JsonNode questions = body.path("questions");
                    assertThat(questions.size()).isEqualTo(2);
                    assertThat(questions.size()).isEqualTo(2);
                })
                .andRespond(withSuccess("""
                        {"answers":{
                            "same_target":{"noul":0.95},
                            "answer_contains_required_information":{"noul":0.96}
                        },"usage":{"input_tokens":120,"output_tokens":12}}
                        """, MediaType.APPLICATION_JSON));

        var scores = client.score(QUESTION, faq("질문", "답변"), null).orElseThrow();

        assertThat(scores.totalTokens()).isEqualTo(132L);
        jevServer.verify();
    }

    @Test
    void selectsJevWhenConfigured() {
        new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(
                        ApplicationConversionService.getSharedInstance()))
                .withUserConfiguration(GeminiFaqAnswerDecisionClient.class, JevFaqAnswerDecisionClient.class)
                .withBean(ObjectMapper.class, JsonMapper::new)
                .withPropertyValues("faq.decision.provider=jev")
                .run(context -> assertThat(context.getBean(FaqAnswerDecisionClient.class))
                        .isInstanceOf(JevFaqAnswerDecisionClient.class));
    }

    private void expectScores(double sameTarget, double requiredInformation, long tokens) {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key"))
                .andExpect(request -> {
                    var mockRequest = (MockClientHttpRequest) request;
                    JsonNode body = objectMapper.readTree(mockRequest.getBodyAsString());
                    assertThat(body.path("model").asString()).isEqualTo("gemini-decision-1");
                    assertThat(body.path("questions").size()).isEqualTo(2);
                    assertThat(body.path("questions").path("same_target").path("type").asString()).isEqualTo("noul");
                    assertThat(body.path("questions").path("answer_contains_required_information").path("type").asString())
                            .isEqualTo("noul");
                    JsonNode input = objectMapper.readTree(body.path("input").asString());
                    assertThat(input.path("user_question").asString()).isEqualTo(QUESTION);
                    assertThat(input.path("conversation_context").asString()).isEqualTo(CONTEXT);
                    assertThat(input.path("faq_question").asString()).isNotBlank();
                    assertThat(input.path("faq_answer").asString()).isNotBlank();
                })
                .andRespond(withSuccess("""
                        {"answers":{
                            "same_target":{"noul":%s},
                            "answer_contains_required_information":{"noul":%s}
                        },"usage":{"total_tokens":%d}}
                        """.formatted(sameTarget, requiredInformation, tokens), MediaType.APPLICATION_JSON));
    }

    private FaqMatch faq(String question, String answer) {
        FaqMatch candidate = mock(FaqMatch.class);
        when(candidate.getQuestion()).thenReturn(question);
        when(candidate.getAnswer()).thenReturn(answer);
        when(candidate.getSimilarity()).thenReturn(0.72);
        return candidate;
    }
}
