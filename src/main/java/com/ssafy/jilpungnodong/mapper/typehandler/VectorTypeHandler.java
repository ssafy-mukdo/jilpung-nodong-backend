package com.ssafy.jilpungnodong.mapper.typehandler;

import java.math.BigDecimal;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * float[] 와 pgvector 의 텍스트 표현 "[0.1,0.2,...]" 를 서로 바꾼다. 이 변환은 여기에서만 한다.
 *
 * PostgreSQL 드라이버가 runtimeOnly 라 PGobject 를 쓸 수 없으므로 문자열로 넘기고,
 * SQL 쪽에서 CAST(#{...} AS vector) 로 바꾼다.
 */
public class VectorTypeHandler extends BaseTypeHandler<float[]> {

    @Override
    public void setNonNullParameter(
            PreparedStatement ps,
            int i,
            float[] parameter,
            JdbcType jdbcType
    ) throws SQLException {
        ps.setString(i, toText(parameter));
    }

    @Override
    public float[] getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return fromText(rs.getString(columnName));
    }

    @Override
    public float[] getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return fromText(rs.getString(columnIndex));
    }

    @Override
    public float[] getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return fromText(cs.getString(columnIndex));
    }

    static String toText(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 12 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            float value = vector[i];
            if (Float.isNaN(value) || Float.isInfinite(value)) {
                throw new IllegalArgumentException("벡터에 NaN/Infinity 가 있습니다. index=" + i);
            }
            if (i > 0) {
                sb.append(',');
            }
            // Float.toString 은 1.0E-10 처럼 지수 표기를 쓸 수 있어 toPlainString 으로 풀어 쓴다.
            // String.format 은 기본 Locale 이 독일어 등이면 소수점이 ',' 가 되므로 쓰지 않는다.
            sb.append(new BigDecimal(Float.toString(value)).toPlainString());
        }
        return sb.append(']').toString();
    }

    static float[] fromText(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() < 2 || trimmed.charAt(0) != '[' || trimmed.charAt(trimmed.length() - 1) != ']') {
            throw new IllegalArgumentException("pgvector 텍스트 형식이 아닙니다.");
        }
        String body = trimmed.substring(1, trimmed.length() - 1);
        if (body.isBlank()) {
            return new float[0];
        }
        String[] parts = body.split(",");
        float[] vector = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            vector[i] = Float.parseFloat(parts[i].trim());
        }
        return vector;
    }
}
