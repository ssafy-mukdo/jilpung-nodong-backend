package com.ssafy.jilpungnodong.mapper.typehandler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Locale;

import org.apache.ibatis.type.JdbcType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VectorTypeHandlerTest {

    private final VectorTypeHandler handler = new VectorTypeHandler();

    @Test
    @DisplayName("float 배열을 pgvector 텍스트로 바꾼다")
    void toText() {
        assertThat(VectorTypeHandler.toText(new float[]{0.1f, -0.25f, 3f})).isEqualTo("[0.1,-0.25,3.0]");
    }

    @Test
    @DisplayName("기본 Locale 이 소수점에 쉼표를 쓰는 환경이어도 점으로 출력한다")
    void toTextIgnoresDefaultLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertThat(String.format("%.1f", 0.5f)).isEqualTo("0,5"); // 이 환경에서 쉼표가 실제로 나오는지 확인
            assertThat(VectorTypeHandler.toText(new float[]{0.5f, 1.25f})).isEqualTo("[0.5,1.25]");
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    @DisplayName("매우 작거나 큰 값도 지수 표기 없이 출력하고 같은 값으로 되돌아온다")
    void roundTripWithoutExponent() {
        float[] vector = {1e-10f, 1.0E10f, -1e-10f, -3.4028235E38f, 1.4E-45f, 0f, 0.123456789f, -0.5f};

        String text = VectorTypeHandler.toText(vector);

        assertThat(text).doesNotContain("E").doesNotContain("e");
        assertThat(VectorTypeHandler.fromText(text)).containsExactly(vector);
    }

    @Test
    @DisplayName("NaN 과 Infinity 는 거부한다")
    void rejectsNonFinite() {
        assertThatThrownBy(() -> VectorTypeHandler.toText(new float[]{1f, Float.NaN}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VectorTypeHandler.toText(new float[]{Float.POSITIVE_INFINITY}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VectorTypeHandler.toText(new float[]{Float.NEGATIVE_INFINITY}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("pgvector 가 돌려주는 텍스트(지수 표기 포함)를 파싱한다")
    void fromTextParsesDatabaseOutput() {
        assertThat(VectorTypeHandler.fromText("[1,2.5,-3e-05,1.5e+20]"))
                .containsExactly(1f, 2.5f, -3e-05f, 1.5e+20f);
        assertThat(VectorTypeHandler.fromText("[]")).isEmpty();
    }

    @Test
    @DisplayName("null 은 null 로, 형식이 아닌 텍스트는 예외로 처리한다")
    void fromTextNullAndInvalid() {
        assertThat(VectorTypeHandler.fromText(null)).isNull();
        assertThatThrownBy(() -> VectorTypeHandler.fromText("1,2,3")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("PreparedStatement 에는 문자열로 바인딩한다")
    void setsParameterAsString() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);

        handler.setParameter(ps, 2, new float[]{0.5f, 1f}, JdbcType.OTHER);

        verify(ps).setString(2, "[0.5,1.0]");
    }

    @Test
    @DisplayName("null 파라미터는 setNull 로 바인딩한다")
    void setsNullParameter() throws Exception {
        PreparedStatement ps = mock(PreparedStatement.class);

        handler.setParameter(ps, 1, null, JdbcType.OTHER);

        verify(ps).setNull(1, JdbcType.OTHER.TYPE_CODE);
    }

    @Test
    @DisplayName("ResultSet 의 문자열을 float 배열로 읽는다")
    void readsResult() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("embedding")).thenReturn("[0.5,1]");
        when(rs.getString("empty")).thenReturn(null);

        assertThat(handler.getResult(rs, "embedding")).containsExactly(0.5f, 1f);
        assertThat(handler.getResult(rs, "empty")).isNull();
    }
}
