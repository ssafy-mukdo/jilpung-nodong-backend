package com.ssafy.jilpungnodong.dto.evaluation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

public record EvaluationCompareRequest(
        @NotNull @Positive Long roomId,
        @NotBlank(message = "질문을 입력해 주세요.")
        @Size(max = 2000, message = "질문은 2,000자 이하여야 합니다.")
        @Pattern(regexp = "[^\\x00]*", message = "질문에 사용할 수 없는 문자가 포함되어 있습니다.")
        String content
) {
    private static final java.util.regex.Pattern SURROUNDING_SPACE =
            java.util.regex.Pattern.compile("^[\\s\\p{Z}\\uFEFF]+|(?<![\\s\\p{Z}\\uFEFF])[\\s\\p{Z}\\uFEFF]+$",
                    java.util.regex.Pattern.UNICODE_CHARACTER_CLASS);

    public EvaluationCompareRequest {
        if (content != null) {
            content = SURROUNDING_SPACE.matcher(content).replaceAll("");
        }
    }

    @JsonCreator
    public static EvaluationCompareRequest fromJson(
            @JsonProperty("roomId") JsonNode roomId,
            @JsonProperty("content") JsonNode content
    ) {
        Long id = roomId != null && roomId.isIntegralNumber() && roomId.canConvertToLong()
                ? roomId.longValue() : null;
        String question = content != null && content.isString() ? content.stringValue() : null;
        return new EvaluationCompareRequest(id, question);
    }
}
