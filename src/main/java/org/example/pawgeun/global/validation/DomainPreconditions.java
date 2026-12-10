package org.example.pawgeun.global.validation;

import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;

/**
 * 엔티티가 스스로 지키는 값 규칙. 요청 DTO의 검증(@NotBlank, @Size)은 빨리 거절하는 1차 방어선이고,
 * 이 클래스는 DTO를 거치지 않는 경로(다른 서비스, 테스트)에서도 깨지지 않게 하는 최종 방어선이다.
 * 모듈과 무관한 규칙이라 global에 둔다. 위반하면 400 INVALID_INPUT과 이유 메시지를 던진다.
 */
public final class DomainPreconditions {

    /**
     * DTO @Pattern용 정규식: 제어 문자(Unicode Cc: 줄바꿈, 탭, 널, C1)가 없는 문자열. requireNoControlChars
     * (Character.isISOControl)와 같은 범위다. 부정 문자 클래스라 줄바꿈과도 매치되어 (?s)가 필요 없다.
     * 이름·품종·습관·종 코드·닉네임 등 한 줄짜리 입력이 함께 쓴다. 널 문자는 PostgreSQL이 저장하지 못한다.
     */
    public static final String NO_CONTROL_CHARS = "[^\\p{Cc}]*";

    private DomainPreconditions() {
    }

    /**
     * 비어 있거나 공백뿐이면 거부하고, 아니면 앞뒤 공백을 뗀 값을 돌려준다.
     * isBlank()와 strip()은 같은 공백 정의(Character.isWhitespace)를 쓰므로,
     * 통과한 값은 깎인 뒤에도 빈 문자열일 수 없다(10강).
     */
    public static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, field + "는 비어 있을 수 없습니다.");
        }
        return value.strip();
    }

    /**
     * 클라이언트가 보낸 필수 값(예: 습관의 category)이 null이면 거부한다.
     * 서버가 조회해서 넣는 값(회원, 종, 반려동물)에는 쓰지 않는다. 그 값이 null이면 서버 버그이므로
     * Objects.requireNonNull로 500과 오류 로그를 남긴다. 400으로 바꾸면 클라이언트 잘못처럼 보이고 버그가 묻힌다.
     */
    public static <T> T requireNonNull(T value, String field) {
        if (value == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, field + "는 비어 있을 수 없습니다.");
        }
        return value;
    }

    /**
     * 줄바꿈·탭·널·C1 같은 제어 문자(Unicode Cc)가 하나라도 있으면 거부한다. 이름처럼 한 줄짜리 값용이다.
     * 일반 공백과 전각 공백은 제어 문자가 아니라 허용한다. 검사는 앞뒤 공백을 떼기 전 원본에 한다(DTO와 같은 판단).
     * 메시지에 입력값을 되돌려 넣지 않는다(로그·응답 오염 방지). null은 통과시킨다.
     */
    public static String requireNoControlChars(String value, String field) {
        if (value != null && value.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    field + "에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.");
        }
        return value;
    }

    /** 최대 길이(글자 수)를 넘으면 거부한다. null은 "값 없음"이라 통과시킨다(필수 여부는 requireText가 본다). */
    public static String requireMaxLength(String value, String field, int max) {
        if (value != null && value.length() > max) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    field + "는 " + max + "자를 넘을 수 없습니다.");
        }
        return value;
    }
}
