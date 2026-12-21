package com.ssafy.jilpungnodong.service.decision;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerScores;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;

import java.util.Optional;

public interface FaqAnswerDecisionClient {

    String model();

    Optional<FaqAnswerScores> score(String question, FaqMatch candidate, String conversationContext);
}
