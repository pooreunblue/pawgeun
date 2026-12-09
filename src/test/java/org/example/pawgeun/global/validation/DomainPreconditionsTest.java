package org.example.pawgeun.global.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;

/** 공통 값 규칙만 확인하는 순수 단위 테스트. 스프링도 DB도 띄우지 않는다. */
class DomainPreconditionsTest {

    @Test
    void requireText는_앞뒤_공백을_떼어_돌려준다() {
        assertThat(DomainPreconditions.requireText(" 뭉치 ", "name")).isEqualTo("뭉치");
        assertThat(DomainPreconditions.requireText("　뭉치　", "name")).isEqualTo("뭉치");
    }

    @Test
    void requireText는_null_빈_문자열_공백만_있는_값을_거부한다() {
        for (String blank : new String[] {null, "", "   ", "\t\n", "　", "\u001C"}) {
            assertThatThrownBy(() -> DomainPreconditions.requireText(blank, "name"))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("name는 비어 있을 수 없습니다.")
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }

    @Test
    void requireMaxLength는_경계값까지_허용하고_넘으면_거부한다() {
        assertThat(DomainPreconditions.requireMaxLength("가".repeat(20), "name", 20)).hasSize(20);
        assertThatThrownBy(() -> DomainPreconditions.requireMaxLength("가".repeat(21), "name", 20))
                .isInstanceOf(BusinessException.class)
                .hasMessage("name는 20자를 넘을 수 없습니다.");
    }

    @Test
    void requireMaxLength는_null을_통과시킨다() {
        assertThat(DomainPreconditions.requireMaxLength(null, "breed", 30)).isNull();
    }

    @Test
    void requireNonNull은_null이면_400_아니면_값을_그대로_돌려준다() {
        assertThat(DomainPreconditions.requireNonNull("HABIT", "category")).isEqualTo("HABIT");
        assertThatThrownBy(() -> DomainPreconditions.requireNonNull(null, "category"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("category는 비어 있을 수 없습니다.")
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
    }

    @Test
    void requireNoControlChars는_줄바꿈_탭_널_C1_제어문자를_거부한다() {
        for (String bad : new String[] {"a\nb", "a\tb", "a\rb", "a\u0000b", "a\u0085b", "a\u007Fb", "코코\n"}) {
            assertThatThrownBy(() -> DomainPreconditions.requireNoControlChars(bad, "name"))
                    .as(bad)
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("name에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        }
    }

    @Test
    void requireNoControlChars는_일반_공백_전각_공백_한글_이모지_null을_통과시킨다() {
        for (String ok : new String[] {"코코 두번째", "코\u3000코", "Coco", "뭉치\uD83D\uDC36", ""}) {
            assertThat(DomainPreconditions.requireNoControlChars(ok, "name")).isEqualTo(ok);
        }
        assertThat(DomainPreconditions.requireNoControlChars(null, "name")).isNull();
    }
}
