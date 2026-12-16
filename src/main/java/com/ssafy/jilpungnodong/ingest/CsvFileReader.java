package com.ssafy.jilpungnodong.ingest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * CSV 를 한 행씩 읽는다(파일 전체를 메모리에 올리지 않는다).
 * 값 안의 쉼표, 줄바꿈, 큰따옴표("")는 CSV 규칙대로 처리되고 CRLF 도 허용한다.
 */
public final class CsvFileReader {

    private static final int BOM = 0xFEFF;

    private CsvFileReader() {
    }

    /**
     * @param requiredColumns 헤더에 반드시 있어야 하는 컬럼. 없으면 첫 행을 읽기 전에 실패한다.
     * @param maxRecords      앞에서부터 이 개수의 행만 읽는다(헤더 제외). 전체를 읽으려면 Long.MAX_VALUE.
     * @param consumer        행을 받는다. 예외를 던지면 읽기를 멈추고 그대로 전파한다.
     */
    public static void forEachRecord(
            Path file,
            List<String> requiredColumns,
            long maxRecords,
            Consumer<CSVRecord> consumer
    ) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            forEachRecord(reader, requiredColumns, maxRecords, consumer);
        } catch (IOException e) {
            throw new IngestFailedException("CSV 파일을 읽을 수 없습니다: " + file.getFileName(), e);
        }
    }

    /** 테스트에서 문자열을 바로 넘길 수 있도록 Reader 를 받는 버전 */
    static void forEachRecord(
            Reader source,
            List<String> requiredColumns,
            long maxRecords,
            Consumer<CSVRecord> consumer
    ) {
        try {
            Reader reader = skipBom(source);
            CSVFormat format = CSVFormat.DEFAULT.builder()
                    .setHeader()
                    .setSkipHeaderRecord(true)
                    .setIgnoreEmptyLines(true)
                    .get();
            try (CSVParser parser = format.parse(reader)) {
                for (String column : requiredColumns) {
                    if (!parser.getHeaderMap().containsKey(column)) {
                        throw new IngestFailedException(
                                "CSV 헤더에 '" + column + "' 컬럼이 없습니다. 헤더=" + parser.getHeaderNames()
                        );
                    }
                }
                long count = 0;
                for (CSVRecord record : parser) {
                    if (count++ >= maxRecords) {
                        break;
                    }
                    consumer.accept(record);
                }
            }
        } catch (IOException e) {
            throw new IngestFailedException("CSV 읽기에 실패했습니다.", e);
        }
    }

    // Excel 이 저장한 UTF-8 CSV 는 맨 앞에 BOM(U+FEFF)이 붙을 수 있다. 남겨 두면 첫 헤더 이름이 "﻿id" 가 된다.
    private static Reader skipBom(Reader source) throws IOException {
        BufferedReader reader = source instanceof BufferedReader buffered ? buffered : new BufferedReader(source);
        reader.mark(1);
        if (reader.read() != BOM) {
            reader.reset();
        }
        return reader;
    }
}
