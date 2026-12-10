package org.example.pawgeun.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;
import org.junit.jupiter.api.Test;

class MemberTest {

    private static Member member(String nickname) {
        return Member.builder().email("a@test.com").passwordHash("hash").nickname(nickname).build();
    }

    @Test
    void 닉네임에_제어_문자가_있으면_DTO를_거치지_않아도_거부한다() {
        for (String bad : new String[] {"ab\u0000cd", "ab\ncd", "ab\tcd", "ab\u0085cd"}) {
            assertThatThrownBy(() -> member(bad))
                    .as(bad)
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("nickname에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }

    @Test
    void 이메일에_제어_문자가_있으면_DTO를_거치지_않아도_거부한다() {
        for (String bad : new String[] {"a\u0000b@test.com", "a\nb@test.com", "a\u0085b@test.com"}) {
            assertThatThrownBy(() -> Member.builder().email(bad).passwordHash("hash").nickname("뭉치").build())
                    .as(bad)
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("email에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }

    @Test
    void 닉네임의_일반_공백_한글_이모지는_허용한다() {
        assertThat(member("뭉치 아빠 🐶").getNickname()).isEqualTo("뭉치 아빠 🐶");
    }
}
