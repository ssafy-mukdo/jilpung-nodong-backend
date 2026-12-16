package com.ssafy.jilpungnodong.mapper;

import static com.ssafy.jilpungnodong.mapper.MapperSqlRenderer.placeholders;
import static com.ssafy.jilpungnodong.mapper.MapperSqlRenderer.searchParams;
import static com.ssafy.jilpungnodong.mapper.MapperSqlRenderer.sql;
import static org.assertj.core.api.Assertions.assertThat;

import com.ssafy.jilpungnodong.entity.Faq;
import com.ssafy.jilpungnodong.mapper.typehandler.VectorTypeHandler;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.ParameterMapping;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * DB 없이 FaqMapper XML 이 파싱되고, 파라미터에 따라 SQL 이 의도대로 만들어지는지 확인한다.
 * pgvector 연산자 자체는 실제 PostgreSQL 에서만 검증할 수 있어 여기서는 다루지 않는다.
 */
class FaqMapperTest {

    private static MapperSqlRenderer renderer;

    @BeforeAll
    static void parseMapperXml() throws Exception {
        renderer = new MapperSqlRenderer("mapper/FaqMapper.xml");
    }

    @Test
    @DisplayName("검색 SQL: activeOnly 에 따라 active 조건이 붙고, 벡터 파라미터는 VectorTypeHandler 로 바인딩된다")
    void searchRespectsActiveOnly() {
        BoundSql all = renderer.render(FaqMapper.class, "search", searchParams(false));
        BoundSql activeOnly = renderer.render(FaqMapper.class, "search", searchParams(true));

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
        Map<String, Object> params = Map.of("sourceKeys", List.of("1", "2", "3"));
        BoundSql bound = renderer.render(FaqMapper.class, "findEmbeddingStates", params);

        assertThat(sql(bound)).endsWith("WHERE source_key IN ( ? , ? , ? )");
        assertThat(bound.getParameterMappings()).hasSize(3);
        // 검수된 행(reviewed_at 있음)을 서비스가 알아볼 수 있도록 reviewed 로 내려 준다.
        assertThat(sql(bound)).contains("(reviewed_at IS NOT NULL) AS reviewed");
    }

    @Test
    @DisplayName("FAQ upsert: 사람이 관리하는 컬럼은 SET 에 없고, 검수된 행은 WHERE 로 갱신하지 않으며, 파라미터는 Faq 필드와 모두 맞는다")
    void upsertLeavesHumanColumnsAlone() {
        Faq faq = Faq.create("1", "c", "t", "q", "a", "{}", "m", "h", "i", new float[]{1f});

        BoundSql bound = renderer.render(FaqMapper.class, "upsert", faq);
        String sql = sql(bound);
        String guard = "WHERE faq.reviewed_at IS NULL";

        assertThat(sql).contains("ON CONFLICT (source_key) DO UPDATE SET")
                .doesNotContain("active").doesNotContain("review_basis").doesNotContain("source_url");
        // 검수 보호 조건은 SET 이 끝난 뒤 마지막 WHERE 에만 있어야 한다. SET 에 reviewed_at 이 들어가면 안 된다.
        assertThat(sql).endsWith(guard);
        String setClause = sql.substring(sql.indexOf("DO UPDATE SET"), sql.lastIndexOf(guard));
        assertThat(setClause).doesNotContain("reviewed_at");
        assertThat(sql).contains("faq.source_metadata || EXCLUDED.source_metadata");
        assertThat(placeholders(sql)).isEqualTo(bound.getParameterMappings().size()).isEqualTo(10);
        assertThat(bound.getParameterMappings()).extracting(ParameterMapping::getProperty).containsExactly(
                "sourceKey",
                "category",
                "title",
                "question",
                "answer",
                "sourceMetadata",
                "embeddingModel",
                "embeddingInputHash",
                "embeddingInput",
                "embedding"
        );
        assertThat(bound.getParameterMappings().get(9).getTypeHandler()).isInstanceOf(VectorTypeHandler.class);
    }

    @Test
    @DisplayName("본문만 갱신하는 SQL 은 임베딩 컬럼을 건드리지 않는다")
    void updateBodyKeepsEmbeddingColumns() {
        BoundSql bound = renderer.render(
                FaqMapper.class,
                "updateBody",
                Faq.createForBodyUpdate("1", "c", "t", "q", "a", "{}")
        );
        String sql = sql(bound);

        assertThat(sql).startsWith("UPDATE").doesNotContain("embedding").doesNotContain("active");
        assertThat(placeholders(sql)).isEqualTo(bound.getParameterMappings().size());
        assertThat(sql).contains("WHERE source_key = ? AND reviewed_at IS NULL AND");
    }

    @Test
    @DisplayName("본문 갱신 SQL: 검수된 행과 바뀐 게 없는 행은 WHERE 에서 걸러 영향받은 행이 0건이 되게 한다")
    void updateBodySkipsReviewedAndUnchangedRows() {
        BoundSql bound = renderer.render(
                FaqMapper.class,
                "updateBody",
                Faq.createForBodyUpdate("1", "c", "t", "q", "a", "{}")
        );

        String sql = sql(bound);
        // SET 에는 reviewed_at 이 없고, WHERE 에만 있다.
        assertThat(sql.substring(0, sql.indexOf(" WHERE "))).doesNotContain("reviewed_at");
        assertThat(sql).contains("(category, title, question, answer) IS DISTINCT FROM (?, ?, ?, ?)")
                .contains("OR NOT (source_metadata @> CAST(? AS jsonb))");
        // SET 5개 + WHERE(키 1개 + 비교 값 4개 + 메타데이터 1개)
        assertThat(bound.getParameterMappings()).extracting(ParameterMapping::getProperty).containsExactly(
                "category",
                "title",
                "question",
                "answer",
                "sourceMetadata",
                "sourceKey",
                "category",
                "title",
                "question",
                "answer",
                "sourceMetadata"
        );
    }
}
