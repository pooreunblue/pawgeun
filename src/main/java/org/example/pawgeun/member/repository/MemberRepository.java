package org.example.pawgeun.member.repository;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Optional;
import org.example.pawgeun.global.persistence.LockTimeouts;
import org.example.pawgeun.member.domain.Member;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface MemberRepository extends JpaRepository<Member, Long> {

    Optional<Member> findByEmail(String email);

    boolean existsByEmail(String email);

    /**
     * 회원 행을 잠근다. 탈퇴와 반려동물 등록이 이 잠금에서 줄을 선다(15강).
     * PostgreSQL에서는 FOR NO KEY UPDATE가 된다. 외래키 검사의 FOR KEY SHARE와는 충돌하지 않으므로,
     * 탈퇴만 잠가서는 등록의 INSERT를 막지 못한다. 그래서 등록도 이 메서드로 잠근다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = LockTimeouts.HINT, value = LockTimeouts.DEFAULT_MILLIS))
    @Query("select m from Member m where m.id = :id")
    Optional<Member> findByIdForUpdate(@Param("id") Long id);
}
