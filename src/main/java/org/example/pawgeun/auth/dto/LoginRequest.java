package org.example.pawgeun.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.example.pawgeun.global.validation.DomainPreconditions;

public record LoginRequest(
        // 제어 문자가 든 값은 계정 조회까지 가지 않게 막는다. 널 문자가 검색 조건으로 PostgreSQL에 가면 500이 된다.
        @NotBlank @Size(max = 100)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "이메일에는 제어 문자를 쓸 수 없습니다.")
        String email,

        @NotBlank String password) {
}
