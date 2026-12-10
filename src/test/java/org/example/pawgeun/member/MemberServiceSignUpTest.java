package org.example.pawgeun.member;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.member.repository.MemberRepository;
import org.example.pawgeun.member.service.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 가입 저장 중 DB가 던진 오류를 "이메일 중복"으로 바꿔도 되는 때는 유니크 위반(SQLState 23505) 하나뿐이다. */
class MemberServiceSignUpTest {

    private final MemberRepository repository = mock(MemberRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final MemberService service = new MemberService(repository, encoder, mock(ApplicationEventPublisher.class));

    private DataIntegrityViolationException violation(String sqlState) {
        return new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("wrapper", new SQLException("db error", sqlState)));
    }

    @Test
    void 유니크_위반이면_EMAIL_DUPLICATED다() {
        when(encoder.encode(any())).thenReturn("hash");
        when(repository.saveAndFlush(any(Member.class))).thenThrow(violation("23505"));

        assertThatThrownBy(() -> service.signUp("a@test.com", "password1", "뭉치"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.EMAIL_DUPLICATED);
    }

    @Test
    void 유니크_위반이_아닌_무결성_오류는_중복으로_둔갑하지_않고_그대로_던진다() {
        when(encoder.encode(any())).thenReturn("hash");
        DataIntegrityViolationException dataError = violation("22021"); // PostgreSQL: invalid byte sequence (0x00)
        when(repository.saveAndFlush(any(Member.class))).thenThrow(dataError);

        assertThatThrownBy(() -> service.signUp("a@test.com", "password1", "뭉치"))
                .isSameAs(dataError);
    }

    @Test
    void 원인에_SQLState가_없는_무결성_오류도_그대로_던진다() {
        when(encoder.encode(any())).thenReturn("hash");
        DataIntegrityViolationException noState = new DataIntegrityViolationException("no cause");
        when(repository.saveAndFlush(any(Member.class))).thenThrow(noState);

        assertThatThrownBy(() -> service.signUp("a@test.com", "password1", "뭉치")).isSameAs(noState);
    }
}
