package org.example.pawgeun.pet.repository;

import java.util.List;
import java.util.Optional;
import org.example.pawgeun.pet.domain.Pet;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PetRepository extends JpaRepository<Pet, Long> {

    /**
     * 소유권 검사가 조회 조건에 들어 있다. 남의 반려동물이면 "없음"과 똑같이 빈 결과가 나온다.
     * species를 함께 읽는다(응답에 종 이름이 들어가고, open-in-view=false라 나중에 지연 로딩할 수 없다).
     */
    @EntityGraph(attributePaths = "species")
    Optional<Pet> findByIdAndMemberId(Long id, Long memberId);

    /** 목록에서도 species를 한 번에 읽어 N+1 쿼리를 막는다. */
    @EntityGraph(attributePaths = "species")
    List<Pet> findAllByMemberIdOrderByIdAsc(Long memberId);

    /** 회원 탈퇴용 일괄 삭제. 엔티티를 하나씩 읽지 않고 DELETE 한 번으로 지운다. */
    @Modifying
    @Query("delete from Pet p where p.member.id = :memberId")
    int deleteAllByMemberId(@Param("memberId") Long memberId);
}
