package com.ssafy.jilpungnodong.service;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * 채팅방 제목을 다듬는 순수 함수 모음. 모델을 부르지 않으므로 단독으로 테스트할 수 있다.
 * 길이는 UTF-16 코드 유닛이 아니라 코드 포인트로 센다(이모지 같은 보충 문자가 반쪽으로 잘리지 않게 한다).
 */
final class ChatRoomTitles {

    /** 모델이 실패했을 때 질문을 잘라 쓰는 대체 제목의 길이. */
    static final int FALLBACK_LENGTH = 30;

    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern LINE_BREAK = Pattern.compile("\\R");

    /** 여는 따옴표와 짝이 되는 닫는 따옴표. 같은 문자로 감싼 따옴표는 같은 문자를 값으로 둔다. */
    private static final Map<Character, Character> QUOTE_PAIRS = Map.ofEntries(
            Map.entry('"', '"'),
            Map.entry('\'', '\''),
            Map.entry('`', '`'),
            Map.entry('\u201C', '\u201D'),
            Map.entry('\u2018', '\u2019'),
            Map.entry('\u300C', '\u300D'),
            Map.entry('\u300E', '\u300F')
    );

    private ChatRoomTitles() {
    }

    /**
     * 모델 응답을 제목으로 다듬는다. 앞뒤 공백을 지우고, 첫 줄만 남기고, 전체를 감싼 따옴표를 벗기고,
     * 최대 길이로 자른다. 쓸 내용이 남지 않으면 빈 문자열이다(호출하는 쪽이 대체 제목을 쓴다).
     */
    static String clean(String raw) {
        if (raw == null) {
            return "";
        }

        String title = LINE_BREAK.split(raw.strip(), 2)[0].strip();
        title = stripWrappingQuotes(title);

        return truncate(title, ChatRoomService.MAX_TITLE_LENGTH).strip();
    }

    /** 질문의 연속된 공백을 한 칸으로 줄이고 대체 제목 길이로 자른다. 질문이 비어 있으면 기본 제목이다. */
    static String fallback(String question) {
        if (question == null) {
            return ChatRoomService.DEFAULT_TITLE;
        }

        String title = truncate(WHITESPACE.matcher(question).replaceAll(" ").strip(), FALLBACK_LENGTH).strip();

        return title.isEmpty() ? ChatRoomService.DEFAULT_TITLE : title;
    }

    /** 코드 포인트 기준으로 maxCodePoints 개까지만 남긴다. */
    static String truncate(String text, int maxCodePoints) {
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }

        return text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }

    /** 처음과 끝이 짝이 맞는 따옴표일 때만 벗긴다(겹쳐 있으면 반복). 한쪽만 있는 따옴표는 본문일 수 있어 둔다. */
    private static String stripWrappingQuotes(String text) {
        String title = text;
        while (title.length() >= 2) {
            Character closing = QUOTE_PAIRS.get(title.charAt(0));
            if (closing == null || title.charAt(title.length() - 1) != closing) {
                break;
            }
            title = title.substring(1, title.length() - 1).strip();
        }

        return title;
    }
}
