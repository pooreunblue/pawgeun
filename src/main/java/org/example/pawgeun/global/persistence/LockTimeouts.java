package org.example.pawgeun.global.persistence;

/**
 * 비관적 락(SELECT ... FOR UPDATE) 조회가 잠금을 기다리는 최대 시간.
 * PostgreSQL은 기본 설정에서 잠금을 무한정 기다린다. 기다리는 동안 요청 스레드와 DB 커넥션이 묶이므로 상한을 둔다.
 * 잠금을 쥐는 작업(수정, 삭제, 습관 교체, 탈퇴)은 모두 짧아서, 3초를 넘기면 비정상으로 보고 끊는다(15강).
 *
 * 쓰는 법: {@code @QueryHints(@QueryHint(name = LockTimeouts.HINT, value = LockTimeouts.DEFAULT_MILLIS))}
 * Hibernate는 이 힌트를 H2에서는 {@code for update wait 3}, PostgreSQL에서는 {@code set local lock_timeout = 3000}으로 바꾼다.
 * 시간을 넘기면 CannotAcquireLockException이 나고 GlobalExceptionHandler가 409로 응답한다.
 */
public final class LockTimeouts {

    public static final String HINT = "jakarta.persistence.lock.timeout";

    /** 어노테이션 값은 컴파일 시점 상수 문자열이어야 해서 숫자가 아니라 문자열로 둔다. 단위는 밀리초. */
    public static final String DEFAULT_MILLIS = "3000";

    private LockTimeouts() {
    }
}
