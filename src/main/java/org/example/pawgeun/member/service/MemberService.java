package org.example.pawgeun.member.service;

import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.member.event.MemberDeletedEvent;
import org.example.pawgeun.member.repository.MemberRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberService {

    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public Member signUp(String email, String rawPassword, String nickname) {
        String normalized = normalizeEmail(email);
        if (memberRepository.existsByEmail(normalized)) {
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }
        Member member = Member.builder()
                .email(normalized)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .nickname(nickname)
                .build();
        try {
            // saveAndFlush: 즉시 DB에 반영해야 유니크 제약 위반을 여기서 잡을 수 있다.
            return memberRepository.saveAndFlush(member);
        } catch (DataIntegrityViolationException e) {
            // 동시 가입으로 existsByEmail 검사를 둘 다 통과한 경우
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }
    }

    public Member getById(Long id) {
        return memberRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
    }

    /**
     * 회원 행을 잠그고 읽는다. 잠금은 호출한 트랜잭션이 끝날 때 풀린다.
     * 다른 모듈이 "이 회원이 탈퇴하는 도중이 아님"을 보장받아야 할 때 쓴다(반려동물 등록).
     * 탈퇴가 먼저 잠갔으면 탈퇴가 끝날 때까지 기다리고, 그사이 회원이 지워졌으면 MEMBER_NOT_FOUND다.
     * 트랜잭션 밖에서 부르면 잠금이 곧바로 풀려 의미가 없으므로 MANDATORY로 강제한다.
     * 이 클래스의 delete는 이 메서드를 부르지 않고 리포지토리를 직접 부른다. 같은 클래스 안의 호출은
     * 프록시를 거치지 않아 MANDATORY 검사가 생략되므로, 검사가 있는 척하지 않으려는 것이다(14강).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Member getByIdForUpdate(Long id) {
        return memberRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
    }

    /**
     * 탈퇴. 회원 모듈은 다른 모듈(반려동물, 앨범...)을 모른다.
     * 이벤트만 발행하면 각 모듈의 리스너가 같은 트랜잭션 안에서 자기 데이터를 지운다.
     *
     * 회원 행부터 잠근다. 잠금 순서는 모든 경로에서 회원 → 반려동물 → 습관이다(15강).
     * 잠그지 않으면 등록과 겹칠 때 순서에 따라 등록이나 탈퇴가 외래키 위반(500)으로 실패한다(12강).
     */
    @Transactional
    public void delete(Long id) {
        Member member = memberRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
        eventPublisher.publishEvent(new MemberDeletedEvent(id));
        memberRepository.delete(member);
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
