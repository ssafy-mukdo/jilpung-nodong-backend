package com.ssafy.jilpungnodong.service.chat;

import com.ssafy.jilpungnodong.dto.search.SourceItem;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class SourceCollectorTest {

    private static SourceItem item(String type, long id) {
        return new SourceItem(type, id, "faq", "key-" + id, "제목", "질문", "답변", null, null, 0.9);
    }

    @Test
    @DisplayName("같은 (type, id) 는 한 번만 담고 처음 나온 순서를 유지한다")
    void dedupesAndKeepsOrder() {
        SourceCollector collector = new SourceCollector();

        collector.addAll(List.of(item("FAQ", 2), item("FAQ", 1)));
        collector.addAll(List.of(item("FAQ", 1), item("RULING", 1), item("FAQ", 3)));

        assertThat(collector.snapshot())
                .extracting(SourceItem::type, SourceItem::id)
                .containsExactly(tuple("FAQ", 2L), tuple("FAQ", 1L), tuple("RULING", 1L), tuple("FAQ", 3L));
    }

    @Test
    @DisplayName("FAQ 1 번과 질의회시 1 번은 다른 출처다")
    void typeIsPartOfIdentity() {
        SourceCollector collector = new SourceCollector();

        collector.addAll(List.of(item("FAQ", 1), item("RULING", 1)));

        assertThat(collector.snapshot()).hasSize(2);
    }

    @Test
    @DisplayName("snapshot 은 복사본이라 바꿔도 수집기에 영향이 없다")
    void snapshotIsCopy() {
        SourceCollector collector = new SourceCollector();
        collector.addAll(List.of(item("FAQ", 1)));

        collector.snapshot().clear();

        assertThat(collector.snapshot()).hasSize(1);
    }

    @Test
    @DisplayName("여러 스레드가 동시에 담아도 빠지거나 중복되지 않는다")
    void threadSafe() throws Exception {
        SourceCollector collector = new SourceCollector();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            IntStream.range(0, 400).forEach(i ->
                    pool.submit(() -> collector.addAll(List.of(item("FAQ", i % 100)))));
        } finally {
            pool.shutdown();
        }
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(collector.snapshot()).hasSize(100);
    }
}
