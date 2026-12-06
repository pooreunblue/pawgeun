package org.example.pawgeun.global.exception;

import lombok.Getter;

/** 서비스 계층에서 "예상 가능한 실패"를 알릴 때 던진다. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    /** 같은 오류 코드라도 원인을 구체적으로 알려 줄 때(예: 어느 날짜가 잘못됐는지). */
    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
