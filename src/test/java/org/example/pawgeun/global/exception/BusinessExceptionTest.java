package org.example.pawgeun.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BusinessExceptionTest {

    @Test
    void 메시지가_null_빈_문자열_공백이면_오류_코드의_기본_메시지를_쓴다() {
        for (String blank : new String[] {null, "", "   ", "\t\n"}) {
            assertThat(new BusinessException(ErrorCode.INVALID_INPUT, blank).getMessage())
                    .as("[" + blank + "]").isEqualTo(ErrorCode.INVALID_INPUT.getMessage());
        }
    }

    @Test
    void 메시지가_있으면_그대로_쓴다() {
        assertThat(new BusinessException(ErrorCode.INVALID_INPUT, "name는 비어 있을 수 없습니다.").getMessage())
                .isEqualTo("name는 비어 있을 수 없습니다.");
    }
}
