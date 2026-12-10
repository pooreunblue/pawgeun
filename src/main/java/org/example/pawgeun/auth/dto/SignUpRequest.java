package org.example.pawgeun.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.example.pawgeun.global.validation.DomainPreconditions;

public record SignUpRequest(
        // @Email은 C0·DEL만 막고 C1 제어 문자(U+0080~U+009F)는 통과시킨다. 로그인과 같은 규칙으로 맞춘다.
        @NotBlank @Email @Size(max = 100)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "이메일에는 제어 문자를 쓸 수 없습니다.")
        String email,

        // BCrypt는 72바이트까지만 읽는다. 바이트=글자 수가 되도록 ASCII 출력 가능 문자만 허용한다.
        @NotBlank
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d)[\\x21-\\x7E]{8,64}$",
                message = "영문과 숫자를 포함한 8~64자(공백 제외, 영문/숫자/특수문자)여야 합니다.")
        String password,

        @NotBlank @Size(min = 2, max = 30)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "닉네임에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
        String nickname
) {
}
