package com.ssafy.jilpungnodong.ingest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 임베딩에 넣을 텍스트를 만드는 규칙. 답변(answer)은 임베딩하지 않고 제목/질문만 쓴다.
 *
 * 같은 입력은 항상 같은 텍스트와 해시가 나와야 재적재할 때 API 호출을 건너뛸 수 있다.
 */
public record EmbeddingInput(String text, Mode mode) {

    public enum Mode {
        /** 제목과 질문이 같아서 질문만 사용 */
        QUESTION_ONLY("question_only"),
        /** 제목 + 줄바꿈 + 질문 */
        TITLE_QUESTION("title_question"),
        /** 질문이 없어서 제목만 사용 */
        TITLE_ONLY("title_only");

        private final String value;

        Mode(String value) {
            this.value = value;
        }

        /** source_metadata 에 저장하고 로그에 찍는 이름 */
        public String value() {
            return value;
        }
    }

    /**
     * @param title    비어 있지 않은 제목
     * @param question 질문. 없으면(엑셀 오류 값 등) null
     */
    public static EmbeddingInput of(String title, String question) {
        String normalizedTitle = normalize(title);
        if (normalizedTitle.isEmpty()) {
            throw new IllegalArgumentException("제목이 비어 있습니다.");
        }
        String normalizedQuestion = question == null ? null : normalize(question);
        if (normalizedQuestion == null || normalizedQuestion.isEmpty()) {
            return new EmbeddingInput(normalizedTitle, Mode.TITLE_ONLY);
        }
        if (normalizedTitle.equals(normalizedQuestion)) {
            return new EmbeddingInput(normalizedQuestion, Mode.QUESTION_ONLY);
        }
        return new EmbeddingInput(normalizedTitle + "\n" + normalizedQuestion, Mode.TITLE_QUESTION);
    }

    public String sha256() {
        return sha256Hex(text);
    }

    /**
     * 엑셀에서 수식 오류가 그대로 내보내진 질문(#NAME, #NAME?)은 질문이 없는 것으로 본다.
     * 비어 있는 값도 null 로 돌려준다.
     */
    public static String cleanQuestion(String raw) {
        String trimmed = trimEnds(raw);
        if (trimmed == null || trimmed.isEmpty() || trimmed.equals("#NAME") || trimmed.equals("#NAME?")) {
            return null;
        }
        return trimmed;
    }

    /** 앞뒤 공백과 연속된 공백/줄바꿈을 공백 한 칸으로 줄인다. */
    public static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        boolean pendingSpace = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isSpace(cp)) {
                pendingSpace = true;
                continue;
            }
            if (pendingSpace && sb.length() > 0) {
                sb.append(' ');
            }
            pendingSpace = false;
            sb.appendCodePoint(cp);
        }
        return sb.toString();
    }

    /** 앞뒤 공백만 제거한다. DB 에는 이렇게 다듬은 원문을 저장한다. null 이면 null. */
    public static String trimEnds(String text) {
        if (text == null) {
            return null;
        }
        int start = 0;
        int end = text.length();
        while (start < end && isSpace(text.codePointAt(start))) {
            start += Character.charCount(text.codePointAt(start));
        }
        while (end > start && isSpace(text.codePointBefore(end))) {
            end -= Character.charCount(text.codePointBefore(end));
        }
        return text.substring(start, end);
    }

    // String.trim()/\s 는 ASCII 공백만 처리해서 NBSP(U+00A0), 전각 공백(U+3000) 등이 남는다.
    // 그래서 유니코드 공백 구분자와 눈에 보이지 않는 폭 0 문자까지 공백으로 본다.
    private static boolean isSpace(int cp) {
        return Character.isWhitespace(cp)
                || Character.isSpaceChar(cp)
                || cp == 0x0085
                || cp == 0x200B // zero width space
                || cp == 0x2060 // word joiner
                || cp == 0xFEFF; // BOM / zero width no-break space
    }

    static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
