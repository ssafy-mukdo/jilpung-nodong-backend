package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.member.CreateMemberRequest;
import com.ssafy.jilpungnodong.dto.member.DeleteMemberRequest;
import com.ssafy.jilpungnodong.dto.member.MemberResponse;
import com.ssafy.jilpungnodong.dto.member.UpdateMemberRequest;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.MemberMapper;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class MemberService {

    private final MemberMapper memberMapper;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public MemberResponse create(CreateMemberRequest request) {
        // BCrypt 입력 제한은 문자 수가 아닌 UTF-8 바이트 수이다.
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        String email = normalizeEmail(request.email());

        if (memberMapper.findByEmail(email) != null) {
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }

        Member member = Member.create(email, passwordEncoder.encode(request.password()), request.nickname());

        try {
            memberMapper.insert(member);
        } catch (DuplicateKeyException ex) {
            // 사전 조회를 동시에 통과한 가입 요청도 UNIQUE 제약으로 차단한다.
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }

        return MemberResponse.from(member);
    }

    @Transactional
    public MemberResponse updateMe(Long memberId, UpdateMemberRequest request) {
        Member member = memberMapper.findById(memberId);
        if (member == null) {
            throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND);
        }

        if (memberMapper.updateNickname(memberId, request.nickname()) == 0) {
            throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND);
        }

        return new MemberResponse(member.getMemberId(), member.getEmail(), request.nickname(), member.getMemberRole());
    }

    @Transactional
    public void deleteMe(Long memberId, DeleteMemberRequest request) {
        Member member = memberMapper.findById(memberId);
        if (member == null) {
            throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND);
        }

        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72
                || !passwordEncoder.matches(request.password(), member.getPassword())) {
            throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
        }

        if (memberMapper.deleteById(memberId) == 0) {
            throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND);
        }
    }

    @Transactional(readOnly = true)
    public MemberResponse getMe(Long memberId) {
        Member member = memberMapper.findById(memberId);

        if (member == null) {
            throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND);
        }

        return MemberResponse.from(member);
    }

    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
