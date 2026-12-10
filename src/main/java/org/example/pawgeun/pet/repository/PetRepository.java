package org.example.pawgeun.pet.repository;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.List;
import java.util.Optional;
import org.example.pawgeun.global.persistence.LockTimeouts;
import org.example.pawgeun.pet.domain.Pet;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

/**
 * 소유권 검사가 조회 조건(id + memberId)에 들어 있다. 남의 반려동물이면 "없음"과 똑같이 빈 결과가 나온다.
 * 아래 세 조회는 용도만 다르다. 무엇을 쓸지는 PetService의 소유권 메서드가 정한다.
 */
public interface PetRepository extends JpaRepository<Pet, Long> {

    /** 응답에 종 이름이 들어가는 조회용. open-in-view=false라 나중에 지연 로딩할 수 없으므로 species를 함께 읽는다. */
    @EntityGraph(attributePaths = "species")
    Optional<Pet> findWithSpeciesByIdAndMemberId(Long id, Long memberId);

    /**
     * SELECT ... FOR UPDATE. 이 행을 잠근 트랜잭션이 끝날 때까지 같은 행을 잠그려는 다른 트랜잭션은 기다린다.
     * 습관 교체·반려동물 삭제처럼 "지우고 다시 쓰는" 작업을 같은 반려동물 단위로 줄 세운다.
     * 3초 넘게 기다리면 포기한다(LockTimeouts).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = LockTimeouts.HINT, value = LockTimeouts.DEFAULT_MILLIS))
    @Query("select p from Pet p where p.id = :id and p.member.id = :memberId")
    Optional<Pet> findByIdAndMemberIdForUpdate(@Param("id") Long id, @Param("memberId") Long memberId);

    /** 엔티티가 필요 없고 "내 것인가"만 알면 될 때. */
    boolean existsByIdAndMemberId(Long id, Long memberId);

    /** 목록에서도 species를 한 번에 읽어 N+1 쿼리를 막는다. */
    @EntityGraph(attributePaths = "species")
    List<Pet> findAllByMemberIdOrderByIdAsc(Long memberId);

    /**
     * 회원 탈퇴용. 이 회원의 반려동물 행을 모두 잠근다. 습관을 지우기 전에 불러서
     * 반려동물 삭제·습관 교체와 같은 순서(반려동물 → 습관)로 잠그게 한다. 순서가 반대면 데드락이 난다(15강).
     * id 순으로 잠가서, 같은 반려동물들을 잠그는 다른 요청과도 순서가 엇갈리지 않게 한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = LockTimeouts.HINT, value = LockTimeouts.DEFAULT_MILLIS))
    @Query("select p.id from Pet p where p.member.id = :memberId order by p.id")
    List<Long> lockIdsByMemberId(@Param("memberId") Long memberId);

    /** 회원 탈퇴용 일괄 삭제. 엔티티를 하나씩 읽지 않고 DELETE 한 번으로 지운다. */
    @Modifying
    @Query("delete from Pet p where p.member.id = :memberId")
    int deleteAllByMemberId(@Param("memberId") Long memberId);
}
