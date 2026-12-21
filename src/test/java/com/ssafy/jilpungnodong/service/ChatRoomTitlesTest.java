package com.ssafy.jilpungnodong.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ChatRoomTitlesTest {

    private static final String EMOJI = "\uD83D\uDE00";

    @Nested
    @DisplayName("모델 응답 다듬기")
    class Clean {

        @Test
        @DisplayName("앞뒤 공백을 지운다")
        void trimsWhitespace() {
            assertThat(ChatRoomTitles.clean("  \t연차 수당 계산 문의  ")).isEqualTo("연차 수당 계산 문의");
        }

        @Test
        @DisplayName("여러 줄이면 첫 줄만 남기고, 앞쪽 빈 줄은 건너뛴다")
        void keepsFirstLineOnly() {
            assertThat(ChatRoomTitles.clean("연차 수당 계산 문의\n설명: 연차를 쓰지 못했을 때입니다.\n끝"))
                    .isEqualTo("연차 수당 계산 문의");
            assertThat(ChatRoomTitles.clean("\r\n\r\n연차 수당 계산 문의\r\n설명")).isEqualTo("연차 수당 계산 문의");
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "\"연차 수당 계산 문의\"",
                "'연차 수당 계산 문의'",
                "`연차 수당 계산 문의`",
                "\u201C연차 수당 계산 문의\u201D",
                "\u2018연차 수당 계산 문의\u2019",
                "\u300C연차 수당 계산 문의\u300D",
                "\u300E연차 수당 계산 문의\u300F",
                "\"'연차 수당 계산 문의'\"",
                " \" 연차 수당 계산 문의 \" "
        })
        @DisplayName("전체를 감싼 따옴표를 벗긴다")
        void stripsWrappingQuotes(String raw) {
            assertThat(ChatRoomTitles.clean(raw)).isEqualTo("연차 수당 계산 문의");
        }

        @Test
        @DisplayName("짝이 맞지 않거나 본문 안에 있는 따옴표는 그대로 둔다")
        void keepsUnbalancedOrInnerQuotes() {
            assertThat(ChatRoomTitles.clean("\"연차 수당 문의")).isEqualTo("\"연차 수당 문의");
            assertThat(ChatRoomTitles.clean("'연차' 수당 문의")).isEqualTo("'연차' 수당 문의");
            assertThat(ChatRoomTitles.clean("\u300C연차\u300D 수당 문의")).isEqualTo("\u300C연차\u300D 수당 문의");
        }

        @Test
        @DisplayName("100자를 넘으면 100자로 자른다")
        void cutsToMaxLength() {
            String cleaned = ChatRoomTitles.clean("가".repeat(150));

            assertThat(cleaned).isEqualTo("가".repeat(ChatRoomService.MAX_TITLE_LENGTH));
        }

        @Test
        @DisplayName("100자 경계에 이모지가 걸려도 반쪽으로 자르지 않는다")
        void doesNotSplitSurrogatePairAtLimit() {
            String cleaned = ChatRoomTitles.clean("가".repeat(99) + EMOJI + EMOJI);

            assertThat(cleaned).isEqualTo("가".repeat(99) + EMOJI);
            assertThat(cleaned.codePointCount(0, cleaned.length())).isEqualTo(100);
            assertThat(Character.isHighSurrogate(cleaned.charAt(cleaned.length() - 1))).isFalse();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\n\n", "\"\"", "''", " \"  \" "})
        @DisplayName("정리하고 남는 내용이 없으면 빈 문자열이다")
        void returnsEmptyWhenNothingLeft(String raw) {
            assertThat(ChatRoomTitles.clean(raw)).isEmpty();
        }
    }

    @Nested
    @DisplayName("대체 제목")
    class Fallback {

        @Test
        @DisplayName("연속된 공백과 줄바꿈을 한 칸으로 줄인다")
        void collapsesWhitespace() {
            assertThat(ChatRoomTitles.fallback("  연차   수당\n\n계산\t방법  ")).isEqualTo("연차 수당 계산 방법");
        }

        @Test
        @DisplayName("NBSP 와 전각 공백도 공백으로 본다")
        void collapsesUnicodeSpaces() {
            assertThat(ChatRoomTitles.fallback("연차\u00A0\u3000수당")).isEqualTo("연차 수당");
        }

        @Test
        @DisplayName("30자를 넘으면 30자로 자른다")
        void cutsToFallbackLength() {
            String fallback = ChatRoomTitles.fallback("가".repeat(50));

            assertThat(fallback).isEqualTo("가".repeat(ChatRoomTitles.FALLBACK_LENGTH));
        }

        @Test
        @DisplayName("30자 경계에 이모지가 걸려도 반쪽으로 자르지 않는다")
        void doesNotSplitSurrogatePairAtLimit() {
            String fallback = ChatRoomTitles.fallback("가".repeat(29) + EMOJI + "나나");

            assertThat(fallback).isEqualTo("가".repeat(29) + EMOJI);
            assertThat(fallback.codePointCount(0, fallback.length())).isEqualTo(30);

            String splitCandidate = ChatRoomTitles.fallback("가".repeat(30) + EMOJI);
            assertThat(splitCandidate).isEqualTo("가".repeat(30));
        }

        @Test
        @DisplayName("자른 끝의 공백은 지운다")
        void stripsTrailingSpaceAfterCut() {
            assertThat(ChatRoomTitles.fallback("가".repeat(29) + " 나나")).isEqualTo("가".repeat(29));
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\n\t", "\u00A0\u3000"})
        @DisplayName("질문에 쓸 내용이 없으면 기본 제목이다")
        void returnsDefaultTitleWhenBlank(String question) {
            assertThat(ChatRoomTitles.fallback(question)).isEqualTo(ChatRoomService.DEFAULT_TITLE);
        }

        @Test
        @DisplayName("30자 이하는 그대로 둔다")
        void keepsShortQuestion() {
            assertThat(ChatRoomTitles.fallback("연차는 며칠인가요?")).isEqualTo("연차는 며칠인가요?");
        }
    }
}
