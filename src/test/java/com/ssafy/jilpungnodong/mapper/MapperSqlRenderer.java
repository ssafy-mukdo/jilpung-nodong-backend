package com.ssafy.jilpungnodong.mapper;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;

/**
 * 매퍼 SQL 테스트 공용 도구. DB 없이 매퍼 XML 만 파싱해 파라미터에 따른 SQL 을 렌더링한다.
 */
final class MapperSqlRenderer {

    private final Configuration configuration = new Configuration();

    MapperSqlRenderer(String resource) throws Exception {
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream in = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(in, configuration, resource, configuration.getSqlFragments()).parse();
        }
    }

    BoundSql render(Class<?> mapper, String statement, Object parameter) {
        return configuration.getMappedStatement(mapper.getName() + "." + statement).getBoundSql(parameter);
    }

    static String sql(BoundSql boundSql) {
        return boundSql.getSql().replaceAll("\\s+", " ").trim();
    }

    static long placeholders(String sql) {
        return sql.chars().filter(c -> c == '?').count();
    }

    static Map<String, Object> searchParams(boolean activeOnly) {
        Map<String, Object> params = new HashMap<>();
        params.put("queryEmbedding", new float[]{0.1f, 0.2f, 0.3f});
        params.put("limit", 5);
        params.put("activeOnly", activeOnly);
        return params;
    }
}
