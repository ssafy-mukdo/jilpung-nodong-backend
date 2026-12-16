package com.ssafy.jilpungnodong.mapper;

import static com.ssafy.jilpungnodong.mapper.MapperSqlRenderer.placeholders;
import static com.ssafy.jilpungnodong.mapper.MapperSqlRenderer.searchParams;
import static com.ssafy.jilpungnodong.mapper.MapperSqlRenderer.sql;
import static org.assertj.core.api.Assertions.assertThat;

import com.ssafy.jilpungnodong.entity.ConsultationCase;
import com.ssafy.jilpungnodong.mapper.typehandler.VectorTypeHandler;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.ParameterMapping;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * DB 없이 ConsultationCaseMapper XML 이 파싱되고, 파라미터에 따라 SQL 이 의도대로 만들어지는지 확인한다.
 * pgvector 연산자 자체는 실제 PostgreSQL 에서만 검증할 수 있어 여기서는 다루지 않는다.
 */
class ConsultationCaseMapperTest {

    private static MapperSqlRenderer renderer;

    @BeforeAll
    static void parseMapperXml() throws Exception {
        renderer = new MapperSqlRenderer("mapper/ConsultationCaseMapper.xml");
    }

    @Test
    @DisplayName("검색 SQL: activeOnly 에 따라 active 조건이 붙고, 벡터 파라미터는 VectorTypeHandler 로 바인딩된다")
    void searchRespectsActiveOnly() {
        BoundSql all = renderer.render(ConsultationCaseMapper.class, "search", searchParams(false));
        BoundSql activeOnly = renderer.render(ConsultationCaseMapper.class, "search", searchParams(true));

        assertThat(sql(all)).doesNotContain("AND active = true").contains("<=>").contains("LIMIT ?");
        assertThat(sql(activeOnly)).contains("WHERE embedding IS NOT NULL AND active = true");
        for (BoundSql bound : List.of(all, activeOnly)) {
            // 유사도 계산, 정렬, LIMIT 에서 각각 한 번씩
            assertThat(placeholders(sql(bound))).isEqualTo(3);
            assertThat(bound.getParameterMappings()).extracting(ParameterMapping::getProperty)
                    .containsExactly("queryEmbedding", "queryEmbedding", "limit");
            assertThat(bound.getParameterMappings().get(0).getTypeHandler()).isInstanceOf(VectorTypeHandler.class);
            assertThat(bound.getParameterMappings().get(1).getTypeHandler()).isInstanceOf(VectorTypeHandler.class);
        }
    }

    @Test
    @DisplayName("임베딩 상태 조회: 키 개수만큼 IN 절 자리표시자가 만들어진다")
    void findEmbeddingStatesExpandsKeys() {
        Map<String, Object> params = Map.of("sourceName", "src", "sourceKeys", List.of("1", "2"));
        BoundSql bound = renderer.render(ConsultationCaseMapper.class, "findEmbeddingStates", params);

        assertThat(sql(bound)).contains("WHERE source_name = ? AND source_key IN ( ? , ? )");
        assertThat(bound.getParameterMappings()).extracting(ParameterMapping::getProperty)
                .startsWith("sourceName").hasSize(3);
        // 상담 사례에는 검수 개념이 없으므로 항상 false
        assertThat(sql(bound)).contains("false AS reviewed");
    }

    @Test
    @DisplayName("상담 사례 upsert: active/excluded_reason 은 SQL 에 없고, (source_name, source_key) 로 충돌을 판단한다")
    void upsertLeavesHumanColumnsAlone() {
        ConsultationCase consultationCase = ConsultationCase.create(
                "s",
                "1",
                "t",
                "q",
                "a",
                LocalDate.of(2020, 1, 1),
                "d",
                "{}",
                "m",
                "h",
                "i",
                new float[]{1f}
        );

        BoundSql bound = renderer.render(ConsultationCaseMapper.class, "upsert", consultationCase);
        String sql = sql(bound);

        assertThat(sql).contains("ON CONFLICT (source_name, source_key) DO UPDATE SET")
                .doesNotContain("active").doesNotContain("excluded_reason");
        assertThat(placeholders(sql)).isEqualTo(bound.getParameterMappings().size()).isEqualTo(12);
        assertThat(bound.getParameterMappings()).extracting(ParameterMapping::getProperty).containsExactly(
                "sourceName",
                "sourceKey",
                "title",
                "question",
                "answer",
                "answeredAt",
                "docNo",
                "sourceMetadata",
                "embeddingModel",
                "embeddingInputHash",
                "embeddingInput",
                "embedding"
        );
    }

    @Test
    @DisplayName("본문만 갱신하는 SQL 은 임베딩 컬럼을 건드리지 않는다")
    void updateBodyKeepsEmbeddingColumns() {
        BoundSql bound = renderer.render(
                ConsultationCaseMapper.class,
                "updateBody",
                ConsultationCase.createForBodyUpdate("s", "1", "t", "q", "a", LocalDate.of(2020, 1, 1), "d", "{}")
        );
        String sql = sql(bound);

        assertThat(sql).startsWith("UPDATE").doesNotContain("embedding").doesNotContain("active");
        assertThat(placeholders(sql)).isEqualTo(bound.getParameterMappings().size());
        assertThat(sql).contains("WHERE source_name = ? AND source_key = ? AND");
    }

    @Test
    @DisplayName("본문 갱신 SQL: 검수된 행과 바뀐 게 없는 행은 WHERE 에서 걸러 영향받은 행이 0건이 되게 한다")
    void updateBodySkipsReviewedAndUnchangedRows() {
        BoundSql bound = renderer.render(
                ConsultationCaseMapper.class,
                "updateBody",
                ConsultationCase.createForBodyUpdate("s", "1", "t", "q", "a", LocalDate.of(2020, 1, 1), "d", "{}")
        );

        String sql = sql(bound);
        // 상담 사례에는 검수 개념이 없으므로 reviewed_at 조건이 없다.
        assertThat(sql).doesNotContain("reviewed_at");
        assertThat(sql).contains("(title, question, answer, answered_at, doc_no) IS DISTINCT FROM (?, ?, ?, ?, ?)")
                .contains("OR NOT (source_metadata @> CAST(? AS jsonb))");
        // SET 6개 + WHERE(키 2개 + 비교 값 5개 + 메타데이터 1개)
        assertThat(bound.getParameterMappings()).extracting(ParameterMapping::getProperty).containsExactly(
                "title",
                "question",
                "answer",
                "answeredAt",
                "docNo",
                "sourceMetadata",
                "sourceName",
                "sourceKey",
                "title",
                "question",
                "answer",
                "answeredAt",
                "docNo",
                "sourceMetadata"
        );
    }
}
