package com.ssafy.jilpungnodong.service.decision;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerScores;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "faq.decision.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiFaqAnswerDecisionClient implements FaqAnswerDecisionClient {

    static final String ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/decisions";

    private static final String MODEL = "gemini-decision-1";
    private static final Map<String, Object> QUESTIONS =
            FaqDecisionRequest.questions("true_description", "false_description");

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;

    @Autowired
    public GeminiFaqAnswerDecisionClient(
            ObjectMapper objectMapper,
            @Value("${faq.decision.gemini.api-key:}") String apiKey,
            @Value("${faq.decision.timeout:5s}") Duration timeout
    ) {
        this(FaqDecisionRequest.createClient(timeout), objectMapper, apiKey);
    }

    GeminiFaqAnswerDecisionClient(RestClient restClient, ObjectMapper objectMapper, String apiKey) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
    }

    @Override
    public String model() {
        return MODEL;
    }

    @Override
    public Optional<FaqAnswerScores> score(String question, FaqMatch candidate, String conversationContext) {
        if (apiKey.isBlank()) {
            return FaqDecisionFailureLog.failed(MODEL, candidate, FaqDecisionFailureLog.KEY_MISSING);
        }

        try {
            String input = FaqDecisionRequest.input(objectMapper, question, candidate, conversationContext);
            JsonNode response = restClient.post()
                    .uri(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("x-goog-api-key", apiKey)
                    .body(Map.of("model", MODEL, "input", input, "questions", QUESTIONS))
                    .retrieve()
                    .body(JsonNode.class);
            Optional<FaqAnswerScores> scores = FaqDecisionRequest.readScores(response, false);
            if (scores.isEmpty()) {
                return FaqDecisionFailureLog.failed(MODEL, candidate, FaqDecisionFailureLog.INVALID_RESPONSE);
            }
            return scores;
        } catch (RestClientException | JacksonException | IllegalArgumentException exception) {
            return FaqDecisionFailureLog.failed(MODEL, candidate, exception);
        }
    }
}
