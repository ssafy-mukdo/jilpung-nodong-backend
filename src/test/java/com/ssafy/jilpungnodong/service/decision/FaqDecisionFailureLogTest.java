package com.ssafy.jilpungnodong.service.decision;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerScores;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;

import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Optional;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 판정 호출이 실패하면 원인 종류를 WARN 한 줄로 남기고, 키와 질문과 응답 본문과 예외 객체는 남기지 않는지 확인한다.
 */
class FaqDecisionFailureLogTest {

    private static final String API_KEY = "secret-key-value";
    private static final String QUESTION = "비밀스러운 질문 원문";
    private static final long FAQ_ID = 42L;

    private final JsonMapper objectMapper = new JsonMapper();
    private final Logger logger = (Logger) LoggerFactory.getLogger(FaqDecisionFailureLog.class);
    private ListAppender<ILoggingEvent> logs;
    private MockRestServiceServer server;
    private GeminiFaqAnswerDecisionClient client;

    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GeminiFaqAnswerDecisionClient(builder.build(), objectMapper, API_KEY);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
    }

    @Test
    void missingKeyWarnsOnceWithoutCallingServer() {
        GeminiFaqAnswerDecisionClient noKey =
                new GeminiFaqAnswerDecisionClient(RestClient.builder().build(), objectMapper, " ");

        assertThat(noKey.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=KEY_MISSING", "status=null");
    }

    @Test
    void jevMissingKeyWarnsOnce() {
        JevFaqAnswerDecisionClient noKey =
                new JevFaqAnswerDecisionClient(RestClient.builder().build(), objectMapper, "", "jev-test");

        assertThat(noKey.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=KEY_MISSING", "model=jev-test");
    }

    @Test
    void authFailureWarnsWithStatusAndNotBody() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"" + API_KEY + " " + QUESTION + "\"}"));

        assertThat(client.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=HTTP_4XX", "status=401", "model=gemini-decision-1", "faqId=" + FAQ_ID);
    }

    @Test
    void serverErrorWarnsWithStatus() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT)).andRespond(withServerError());

        assertThat(client.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=HTTP_5XX", "status=500");
    }

    @Test
    void timeoutWarnsAsTimeout() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andRespond(withException(new HttpTimeoutException("request timed out")));

        assertThat(client.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=TIMEOUT", "status=null");
    }

    @Test
    void connectionFailureWarnsAsNetwork() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andRespond(withException(new java.io.IOException("connection reset")));

        assertThat(client.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=NETWORK");
    }

    @Test
    void responseWithoutScoresWarnsAsInvalidResponse() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andRespond(withSuccess("{\"answers\":{}}", MediaType.APPLICATION_JSON));

        assertThat(client.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=INVALID_RESPONSE");
    }

    @Test
    void malformedJsonWarnsAsInvalidResponse() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT))
                .andRespond(withSuccess("not-json " + API_KEY, MediaType.APPLICATION_JSON));

        assertThat(client.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=INVALID_RESPONSE");
    }

    @Test
    void jevAuthFailureWarnsOnce() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer jevServer = MockRestServiceServer.bindTo(builder).build();
        JevFaqAnswerDecisionClient jev =
                new JevFaqAnswerDecisionClient(builder.build(), objectMapper, API_KEY, "jev-test");
        jevServer.expect(requestTo(JevFaqAnswerDecisionClient.ENDPOINT))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThat(jev.score(QUESTION, candidate(), null)).isEmpty();

        assertSingleWarn("cause=HTTP_4XX", "status=403", "model=jev-test");
    }

    @Test
    void successfulCallLogsNothing() {
        server.expect(requestTo(GeminiFaqAnswerDecisionClient.ENDPOINT)).andRespond(withSuccess("""
                {"answers":{
                    "same_target":{"noul":0.9},
                    "answer_contains_required_information":{"noul":0.95}
                },"usage":{"total_tokens":10}}
                """, MediaType.APPLICATION_JSON));

        Optional<FaqAnswerScores> scores = client.score(QUESTION, candidate(), null);

        assertThat(scores).isPresent();
        assertThat(logs.list).isEmpty();
    }

    private FaqMatch candidate() {
        FaqMatch candidate = mock(FaqMatch.class);
        when(candidate.getFaqId()).thenReturn(FAQ_ID);
        when(candidate.getQuestion()).thenReturn("FAQ 질문");
        when(candidate.getAnswer()).thenReturn("FAQ 답변");
        return candidate;
    }

    /** WARN 이 정확히 한 줄이고, 기대한 조각을 담으며, 키와 질문과 예외 객체를 담지 않는지 본다. */
    private void assertSingleWarn(String... expectedParts) {
        List<ILoggingEvent> events = logs.list;
        assertThat(events).hasSize(1);

        ILoggingEvent event = events.getFirst();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains(expectedParts)
                .doesNotContain(API_KEY, QUESTION, "FAQ 질문", "FAQ 답변", "x-goog-api-key");
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(event.getMarkerList()).isNull();
        assertThat(event.getMDCPropertyMap()).doesNotContainValue(API_KEY);
    }
}
