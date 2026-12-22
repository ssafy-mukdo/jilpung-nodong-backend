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
@ConditionalOnProperty(name = "faq.decision.provider", havingValue = "jev")
public class JevFaqAnswerDecisionClient implements FaqAnswerDecisionClient {

    static final String ENDPOINT = "https://api.typesafe.ai/v1/systemone";

    private static final Map<String, Object> QUESTIONS =
            FaqDecisionRequest.questions("true", "false");

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;

    @Autowired
    public JevFaqAnswerDecisionClient(
            ObjectMapper objectMapper,
            @Value("${faq.decision.jev.api-key:}") String apiKey,
            @Value("${faq.decision.jev.model:jev-1.16.0}") String model,
            @Value("${faq.decision.timeout:5s}") Duration timeout
    ) {
        this(FaqDecisionRequest.createClient(timeout), objectMapper, apiKey, model);
    }

    JevFaqAnswerDecisionClient(RestClient restClient, ObjectMapper objectMapper, String apiKey, String model) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public Optional<FaqAnswerScores> score(String question, FaqMatch candidate, String conversationContext) {
        if (apiKey.isBlank()) {
            return FaqDecisionFailureLog.failed(model, candidate, FaqDecisionFailureLog.KEY_MISSING);
        }

        try {
            String input = FaqDecisionRequest.input(objectMapper, question, candidate, conversationContext);
            JsonNode response = restClient.post()
                    .uri(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> headers.setBearerAuth(apiKey))
                    .body(Map.of("model", model, "state", input, "questions", QUESTIONS))
                    .retrieve()
                    .body(JsonNode.class);
            Optional<FaqAnswerScores> scores = FaqDecisionRequest.readScores(response, true);
            if (scores.isEmpty()) {
                return FaqDecisionFailureLog.failed(model, candidate, FaqDecisionFailureLog.INVALID_RESPONSE);
            }
            return scores;
        } catch (RestClientException | JacksonException | IllegalArgumentException exception) {
            return FaqDecisionFailureLog.failed(model, candidate, exception);
        }
    }
}
