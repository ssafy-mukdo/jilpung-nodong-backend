package com.ssafy.jilpungnodong.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.csv.CSVRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CsvFileReaderTest {

    private static final String CASE_HEADER = "\"id\",\"title\",\"question\",\"answer\",\"answer_date\",\"doc_no\"";

    private static List<CSVRecord> read(String csv, List<String> columns) {
        List<CSVRecord> records = new ArrayList<>();
        CsvFileReader.forEachRecord(new StringReader(csv), columns, Long.MAX_VALUE, records::add);
        return records;
    }

    @Test
    @DisplayName("따옴표 안의 쉼표, 줄바꿈, 큰따옴표(\"\")와 CRLF 를 읽는다")
    void readsQuotedFields() {
        String csv = CASE_HEADER + "\r\n"
                + "\"1\",\"제목, 쉼표\",\"첫 줄\r\n둘째 줄\",\"그는 \"\"해고\"\"라고 했다\",\"2020-01-31\",\"근로기준과-1\"\r\n";

        List<CSVRecord> records = read(csv, IngestRow.CASE_COLUMNS);

        assertThat(records).hasSize(1);
        IngestRow row = IngestRow.fromCase(records.get(0));
        assertThat(row.title()).isEqualTo("제목, 쉼표");
        assertThat(row.question()).isEqualTo("첫 줄\r\n둘째 줄");
        assertThat(row.answer()).isEqualTo("그는 \"해고\"라고 했다");
        assertThat(row.embeddingInput().text()).isEqualTo("제목, 쉼표\n첫 줄 둘째 줄");
    }

    @Test
    @DisplayName("파일 맨 앞의 BOM 을 무시한다")
    void skipsBom() {
        String csv = "﻿" + CASE_HEADER + "\r\n\"1\",\"제목\",\"질문\",\"답변\",\"\",\"\"\r\n";

        List<CSVRecord> records = read(csv, IngestRow.CASE_COLUMNS);

        assertThat(records).hasSize(1);
        assertThat(IngestRow.fromCase(records.get(0)).sourceKey()).isEqualTo("1");
    }

    @Test
    @DisplayName("빈 날짜와 빈 문서번호는 null 로 읽고, 날짜는 yyyy-MM-dd 로 파싱한다")
    void emptyDateAndDocNo() {
        String csv = CASE_HEADER + "\r\n"
                + "\"1\",\"제목\",\"질문\",\"답변\",\"\",\"\"\r\n"
                + "\"2\",\"제목\",\"질문\",\"답변\",\"2019-12-05\",\"  임금복지과-12 \"\r\n";

        List<CSVRecord> records = read(csv, IngestRow.CASE_COLUMNS);

        IngestRow empty = IngestRow.fromCase(records.get(0));
        assertThat(empty.answeredAt()).isNull();
        assertThat(empty.docNo()).isNull();
        IngestRow filled = IngestRow.fromCase(records.get(1));
        assertThat(filled.answeredAt()).isEqualTo(LocalDate.of(2019, 12, 5));
        assertThat(filled.docNo()).isEqualTo("임금복지과-12");
    }

    @Test
    @DisplayName("날짜 형식이 틀리면 본문 없이 사유만 담은 예외를 던진다")
    void invalidDate() {
        String csv = CASE_HEADER + "\r\n\"1\",\"제목\",\"질문\",\"비밀 답변\",\"2019/12/05\",\"\"\r\n";
        CSVRecord record = read(csv, IngestRow.CASE_COLUMNS).get(0);

        assertThatThrownBy(() -> IngestRow.fromCase(record))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("answer_date")
                .hasMessageNotContaining("비밀 답변");
    }

    @Test
    @DisplayName("question 이 #NAME 이면 null 로 두고 제목만으로 임베딩 입력을 만든다")
    void errorValueQuestion() {
        String csv = CASE_HEADER + "\r\n\"1\",\"제목\",\"#NAME\",\"답변\",\"\",\"\"\r\n";

        IngestRow row = IngestRow.fromCase(read(csv, IngestRow.CASE_COLUMNS).get(0));

        assertThat(row.question()).isNull();
        assertThat(row.embeddingInput().mode()).isEqualTo(EmbeddingInput.Mode.TITLE_ONLY);
        assertThat(row.embeddingInput().text()).isEqualTo("제목");
    }

    @Test
    @DisplayName("FAQ 는 질문이 오류 값이거나 필수 값이 비면 행을 거부한다")
    void faqRequiresValues() {
        String header = "\"id\",\"category\",\"title\",\"question\",\"answer\"\r\n";
        List<CSVRecord> records = read(header
                + "\"1\",\"근로시간\",\"제목\",\"#NAME\",\"답변\"\r\n"
                + "\"2\",\"\",\"제목\",\"질문\",\"답변\"\r\n"
                + "\"3\",\"근로시간\",\"제목\",\"질문\",\"답변\"\r\n", IngestRow.FAQ_COLUMNS);

        assertThatThrownBy(() -> IngestRow.fromFaq(records.get(0))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IngestRow.fromFaq(records.get(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("category");
        assertThat(IngestRow.fromFaq(records.get(2)).category()).isEqualTo("근로시간");
    }

    @Test
    @DisplayName("열이 모자란 행은 예외 대신 비어 있는 값으로 취급해 거부한다")
    void shortRecord() {
        String csv = CASE_HEADER + "\r\n\"1\",\"제목\"\r\n";
        CSVRecord record = read(csv, IngestRow.CASE_COLUMNS).get(0);

        assertThatThrownBy(() -> IngestRow.fromCase(record)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("필수 헤더가 없으면 행을 읽기 전에 실패한다")
    void missingHeader() {
        String csv = "\"id\",\"title\"\r\n\"1\",\"제목\"\r\n";

        assertThatThrownBy(() -> read(csv, IngestRow.CASE_COLUMNS))
                .isInstanceOf(IngestFailedException.class)
                .hasMessageContaining("question");
    }

    @Test
    @DisplayName("maxRecords 만큼만 읽는다")
    void limit() {
        String csv = CASE_HEADER + "\r\n"
                + "\"1\",\"a\",\"q\",\"x\",\"\",\"\"\r\n"
                + "\"2\",\"b\",\"q\",\"x\",\"\",\"\"\r\n"
                + "\"3\",\"c\",\"q\",\"x\",\"\",\"\"\r\n";
        List<CSVRecord> records = new ArrayList<>();

        CsvFileReader.forEachRecord(new StringReader(csv), IngestRow.CASE_COLUMNS, 2, records::add);

        assertThat(records).extracting(r -> r.get("id")).containsExactly("1", "2");
    }

    @Test
    @DisplayName("파일 경로로도 UTF-8 로 읽는다")
    void readsFile(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sample.csv");
        Files.writeString(
                file,
                "﻿" + CASE_HEADER + "\r\n\"1\",\"제목\",\"질문\",\"답변\",\"\",\"\"\r\n",
                StandardCharsets.UTF_8
        );
        List<CSVRecord> records = new ArrayList<>();

        CsvFileReader.forEachRecord(file, IngestRow.CASE_COLUMNS, Long.MAX_VALUE, records::add);

        assertThat(records).hasSize(1);
        assertThat(records.get(0).get("title")).isEqualTo("제목");
    }

    @Test
    @DisplayName("source_metadata 에는 임베딩 입력 방식과 파일 이름이 들어간다")
    void sourceMetadata() {
        String csv = CASE_HEADER + "\r\n\"1\",\"제목\",\"질문\",\"답변\",\"\",\"\"\r\n";
        IngestRow row = IngestRow.fromCase(read(csv, IngestRow.CASE_COLUMNS).get(0));

        assertThat(row.sourceMetadataJson("rulings_qa.csv"))
                .isEqualTo("{\"embedding_input_mode\":\"title_question\",\"source_file\":\"rulings_qa.csv\"}");
    }
}
