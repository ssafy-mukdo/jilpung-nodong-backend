package com.ssafy.jilpungnodong.ingest;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.csv.CSVRecord;
import tools.jackson.databind.json.JsonMapper;

/**
 * CSV 한 행을 검증하고 다듬은 결과. 두 CSV(FAQ, 상담 사례)가 같은 모양으로 취급된다.
 * 사용하지 않는 값(예: FAQ 의 answeredAt)은 null 이다.
 *
 * 본문(title/question/answer)은 앞뒤 공백만 제거한 원문이고, 임베딩에 들어가는 텍스트는 embeddingInput 에 따로 있다.
 */
public record IngestRow(
        String sourceKey,
        String category,
        String title,
        String question,
        String answer,
        LocalDate answeredAt,
        String docNo,
        EmbeddingInput embeddingInput
) {

    public static final List<String> FAQ_COLUMNS = List.of("id", "category", "title", "question", "answer");
    public static final List<String> CASE_COLUMNS =
            List.of("id", "title", "question", "answer", "answer_date", "doc_no");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * @throws IllegalArgumentException 필수 값이 없을 때. 메시지에는 본문을 넣지 않는다.
     */
    public static IngestRow fromFaq(CSVRecord record) {
        String title = required(record, "title");
        String question = EmbeddingInput.cleanQuestion(value(record, "question"));
        if (question == null) {
            throw new IllegalArgumentException("question 이 비어 있거나 오류 값입니다.");
        }
        return new IngestRow(
                required(record, "id"),
                required(record, "category"),
                title,
                question,
                required(record, "answer"),
                null,
                null,
                EmbeddingInput.of(title, question)
        );
    }

    public static IngestRow fromCase(CSVRecord record) {
        String title = required(record, "title");
        // 질문이 #NAME 같은 오류 값이면 null 로 두고, 임베딩은 제목만으로 만든다.
        String question = EmbeddingInput.cleanQuestion(value(record, "question"));
        return new IngestRow(
                required(record, "id"),
                null,
                title,
                question,
                required(record, "answer"),
                parseDate(value(record, "answer_date")),
                emptyToNull(EmbeddingInput.trimEnds(value(record, "doc_no"))),
                EmbeddingInput.of(title, question)
        );
    }

    /** source_metadata 에 저장할 JSON. 임베딩 입력 방식과 원본 파일 이름을 남긴다. */
    public String sourceMetadataJson(String sourceFile) {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("embedding_input_mode", embeddingInput.mode().value());
        metadata.put("source_file", sourceFile);
        return JSON.writeValueAsString(metadata);
    }

    private static String required(CSVRecord record, String column) {
        String value = EmbeddingInput.trimEnds(value(record, column));
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException(column + " 값이 비어 있습니다.");
        }
        return value;
    }

    // 열 개수가 헤더보다 적은 깨진 행에서 get(name)이 예외를 던지지 않도록 isSet 으로 먼저 확인한다.
    private static String value(CSVRecord record, String column) {
        return record.isSet(column) ? record.get(column) : null;
    }

    private static LocalDate parseDate(String raw) {
        String trimmed = emptyToNull(EmbeddingInput.trimEnds(raw));
        if (trimmed == null) {
            return null;
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("answer_date 형식이 yyyy-MM-dd 가 아닙니다.");
        }
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
