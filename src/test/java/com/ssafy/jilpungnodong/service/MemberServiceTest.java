package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.member.CreateMemberRequest;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.MemberRole;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class MemberServiceTest {
    private final MemberMapper mapper = mock(MemberMapper.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final MemberService service = new MemberService(mapper, encoder);

    @Test
    @DisplayName("가입 시 이메일을 소문자로 통일하고 비밀번호를 해시하며 USER 권한을 부여한다")
    void createMember() {
        when(mapper.insert(any())).thenAnswer(invocation -> {
            Member member = invocation.getArgument(0);
            assertThat(member.getEmail()).isEqualTo("user@example.com");
            assertThat(encoder.matches("password123", member.getPassword())).isTrue();
            assertThat(member.getMemberRole()).isEqualTo(MemberRole.USER);
            // 실제 Mapper의 생성 PK 주입을 테스트에서 재현한다.
            ReflectionTestUtils.setField(member, "memberId", 1L);
            return 1;
        });
        assertThat(service.create(new CreateMemberRequest("USER@example.com", "password123", "  테스트회원  ")).memberId())
                .isEqualTo(1L);
        verify(mapper, never()).findById(any());
    }

    @Test
    @DisplayName("동시 가입 중 UNIQUE 제약에 걸려도 이메일 중복 오류를 반환한다")
    void duplicateRace() {
        when(mapper.insert(any())).thenThrow(new DuplicateKeyException("duplicate"));
        assertThatThrownBy(() -> service.create(new CreateMemberRequest("user@example.com", "password123", "테스트회원")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.EMAIL_DUPLICATED));
    }

    @Test
    @DisplayName("한글 비밀번호도 BCrypt의 72바이트 제한을 검증한다")
    void passwordByteLimit() {
        assertThatThrownBy(() -> service.create(new CreateMemberRequest("user@example.com", "가".repeat(25), "테스트회원")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        verifyNoInteractions(mapper);
    }
}
