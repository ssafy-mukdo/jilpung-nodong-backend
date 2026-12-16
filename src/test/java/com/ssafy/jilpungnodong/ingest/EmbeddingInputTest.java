package com.ssafy.jilpungnodong.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EmbeddingInputTest {

    @Test
    @DisplayName("제목과 질문이 같으면 질문만 사용한다")
    void questionOnly() {
        EmbeddingInput input = EmbeddingInput.of("연차 휴가 계산", "연차  휴가\n계산");

        assertThat(input.mode()).isEqualTo(EmbeddingInput.Mode.QUESTION_ONLY);
        assertThat(input.text()).isEqualTo("연차 휴가 계산");
    }

    @Test
    @DisplayName("제목과 질문이 다르면 제목, 줄바꿈, 질문 순서로 합친다")
    void titleQuestion() {
        EmbeddingInput input = EmbeddingInput.of("  연차 휴가 ", "입사 첫해\r\n연차는   며칠인가요?");

        assertThat(input.mode()).isEqualTo(EmbeddingInput.Mode.TITLE_QUESTION);
        assertThat(input.text()).isEqualTo("연차 휴가\n입사 첫해 연차는 며칠인가요?");
    }

    @Test
    @DisplayName("질문이 없으면 제목만 사용한다")
    void titleOnly() {
        EmbeddingInput input = EmbeddingInput.of("퇴직금 산정", null);

        assertThat(input.mode()).isEqualTo(EmbeddingInput.Mode.TITLE_ONLY);
        assertThat(input.text()).isEqualTo("퇴직금 산정");
    }

    @Test
    @DisplayName("공백뿐인 질문은 질문이 없는 것으로 본다")
    void blankQuestionIsTitleOnly() {
        assertThat(EmbeddingInput.of("제목", " \n\t ").mode()).isEqualTo(EmbeddingInput.Mode.TITLE_ONLY);
    }

    @Test
    @DisplayName("제목이 비어 있으면 거부한다")
    void blankTitle() {
        assertThatThrownBy(() -> EmbeddingInput.of("   ", "질문")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("NBSP, 전각 공백, 폭 0 공백, BOM 도 공백으로 정규화한다")
    void normalizesUnicodeSpaces() {
        String raw = "﻿ 휴가　　신청​방법 \t\n끝 ";

        assertThat(EmbeddingInput.normalize(raw)).isEqualTo("휴가 신청 방법 끝");
        // 비교 기준: String.trim()/\s 는 이 문자들을 지우지 못한다
        assertThat(raw.trim().replaceAll("\\s+", " ")).isNotEqualTo("휴가 신청 방법 끝");
    }

    @Test
    @DisplayName("공백만 다른 제목과 질문은 같은 것으로 본다")
    void titleEqualsQuestionAfterNormalization() {
        EmbeddingInput input = EmbeddingInput.of("해고 예고  수당", "해고 예고\n수당");

        assertThat(input.mode()).isEqualTo(EmbeddingInput.Mode.QUESTION_ONLY);
        assertThat(input.text()).isEqualTo("해고 예고 수당");
    }

    @Test
    @DisplayName("#NAME 질문은 null 로 바꾼다")
    void cleanQuestionErrorValue() {
        assertThat(EmbeddingInput.cleanQuestion("#NAME")).isNull();
        assertThat(EmbeddingInput.cleanQuestion("  #NAME? ")).isNull();
        assertThat(EmbeddingInput.cleanQuestion("")).isNull();
        assertThat(EmbeddingInput.cleanQuestion(null)).isNull();
        assertThat(EmbeddingInput.cleanQuestion("#NAME 이 포함된 일반 질문")).isEqualTo("#NAME 이 포함된 일반 질문");
    }

    @Test
    @DisplayName("본문은 앞뒤 공백만 제거하고 안쪽 줄바꿈은 그대로 둔다")
    void trimEndsKeepsInnerWhitespace() {
        assertThat(EmbeddingInput.trimEnds("  첫 줄\n둘째  줄 \r\n")).isEqualTo("첫 줄\n둘째  줄");
        assertThat(EmbeddingInput.trimEnds(null)).isNull();
    }

    @Test
    @DisplayName("해시는 같은 입력에 항상 같고, 입력이 다르면 달라진다")
    void hashIsDeterministic() {
        EmbeddingInput a = EmbeddingInput.of("제목", "질문");
        EmbeddingInput b = EmbeddingInput.of(" 제목 ", "질문\n");
        EmbeddingInput c = EmbeddingInput.of("제목", "다른 질문");

        assertThat(a.sha256()).isEqualTo(b.sha256()).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(a.sha256()).isNotEqualTo(c.sha256());
        // SHA-256("abc") 의 알려진 값으로 알고리즘과 UTF-8 인코딩을 확인한다
        assertThat(EmbeddingInput.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
