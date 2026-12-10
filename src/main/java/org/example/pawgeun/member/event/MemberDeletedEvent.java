package org.example.pawgeun.member.event;

/**
 * 회원이 탈퇴할 때 발행된다. 회원 행이 지워지기 직전, 같은 트랜잭션 안에서 전달된다.
 * 회원을 참조하는 모듈은 이 이벤트를 듣고 자기 데이터를 먼저 지운다.
 */
public record MemberDeletedEvent(Long memberId) {
}
