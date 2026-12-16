package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.member.CreateMemberRequest;
import com.ssafy.jilpungnodong.dto.member.DeleteMemberRequest;
import com.ssafy.jilpungnodong.dto.member.UpdateMemberRequest;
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

    @Test
    @DisplayName("회원 조회 후 닉네임을 변경하고 재조회 없이 변경된 응답을 반환한다")
    void updatesNicknameWithoutReloadingMember() {
        Member member = Member.create("user@example.com", "password-hash", "기존닉네임");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        when(mapper.findById(1L)).thenReturn(member);
        when(mapper.updateNickname(1L, "변경닉네임")).thenReturn(1);

        var response = service.updateMe(1L, new UpdateMemberRequest("  변경닉네임  "));

        assertThat(response.memberId()).isEqualTo(1L);
        assertThat(response.email()).isEqualTo("user@example.com");
        assertThat(response.nickname()).isEqualTo("변경닉네임");
        assertThat(response.memberRole()).isEqualTo(MemberRole.USER);
        var order = inOrder(mapper);
        order.verify(mapper).findById(1L);
        order.verify(mapper).updateNickname(1L, "변경닉네임");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    @DisplayName("회원이 없으면 닉네임 변경을 실행하지 않는다")
    void rejectsNicknameUpdateForMissingMember() {
        assertThatThrownBy(() -> service.updateMe(1L, new UpdateMemberRequest("변경닉네임")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND));
        verify(mapper).findById(1L);
        verify(mapper, never()).updateNickname(any(), any());
    }

    @Test
    @DisplayName("회원 조회 후 변경 대상이 삭제되면 회원 없음 오류를 반환한다")
    void rejectsNicknameUpdateWhenMemberDisappears() {
        when(mapper.findById(1L)).thenReturn(Member.create("user@example.com", "hash", "기존닉네임"));
        when(mapper.updateNickname(1L, "변경닉네임")).thenReturn(0);

        assertThatThrownBy(() -> service.updateMe(1L, new UpdateMemberRequest("변경닉네임")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND));
        var order = inOrder(mapper);
        order.verify(mapper).findById(1L);
        order.verify(mapper).updateNickname(1L, "변경닉네임");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    @DisplayName("내 정보 조회 대상이 없으면 회원 없음 오류를 반환한다")
    void rejectsGetMeForMissingMember() {
        assertThatThrownBy(() -> service.getMe(1L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND));
        verify(mapper).findById(1L);
    }

    @Test
    @DisplayName("탈퇴 대상이 없으면 삭제하지 않는다")
    void rejectsWithdrawalForMissingMember() {
        assertThatThrownBy(() -> service.deleteMe(1L, new DeleteMemberRequest("password123")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND));
        verify(mapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("비밀번호가 다르면 탈퇴 삭제를 실행하지 않는다")
    void rejectsWithdrawalForWrongPassword() {
        when(mapper.findById(1L)).thenReturn(Member.create("user@example.com", encoder.encode("password123"), "회원"));
        assertThatThrownBy(() -> service.deleteMe(1L, new DeleteMemberRequest("wrong-password")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.PASSWORD_MISMATCH));
        verify(mapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("확인 후 탈퇴 대상이 사라지면 회원 없음 오류를 반환한다")
    void rejectsWithdrawalWhenDeleteAffectsNoRows() {
        when(mapper.findById(1L)).thenReturn(Member.create("user@example.com", encoder.encode("password123"), "회원"));
        when(mapper.deleteById(1L)).thenReturn(0);
        assertThatThrownBy(() -> service.deleteMe(1L, new DeleteMemberRequest("password123")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND));
        verify(mapper).deleteById(1L);
    }

}
