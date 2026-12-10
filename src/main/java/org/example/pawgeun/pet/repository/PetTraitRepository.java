package org.example.pawgeun.pet.repository;

import java.util.List;
import org.example.pawgeun.pet.domain.PetTrait;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PetTraitRepository extends JpaRepository<PetTrait, Long> {

    List<PetTrait> findAllByPetIdOrderByIdAsc(Long petId);

    /**
     * 일괄 삭제는 영속성 컨텍스트(1차 캐시)를 거치지 않고 DB에 바로 DELETE를 보낸다.
     * 그래서 이 메서드를 부르기 전에 같은 트랜잭션에서 PetTrait을 읽어 두지 않는다(읽어 두면 캐시와 DB가 어긋난다).
     */
    @Modifying
    @Query("delete from PetTrait t where t.pet.id = :petId")
    int deleteAllByPetId(@Param("petId") Long petId);

    @Modifying
    @Query("delete from PetTrait t where t.pet.id in (select p.id from Pet p where p.member.id = :memberId)")
    int deleteAllByMemberId(@Param("memberId") Long memberId);
}
