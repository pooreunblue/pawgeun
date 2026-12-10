package org.example.pawgeun.pet.dto;

import java.time.LocalDate;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.PetStatus;

/** 소유자 정보(member)는 넣지 않는다. 요청한 사람이 곧 소유자다. */
public record PetResponse(
        Long id,
        String name,
        String speciesCode,
        String speciesName,
        String breed,
        LocalDate birthDate,
        LocalDate adoptedDate,
        LocalDate passedDate,
        PetStatus status
) {

    /**
     * pet.species를 읽는다. species가 이미 로딩되어 있거나(PetRepository의 @EntityGraph),
     * 트랜잭션 안이라 지연 로딩할 수 있어야 한다(수정 경로). open-in-view=false라 트랜잭션 밖에서 부르면 실패한다(11강).
     */
    public static PetResponse from(Pet pet) {
        return new PetResponse(
                pet.getId(),
                pet.getName(),
                pet.getSpecies().getCode(),
                pet.getSpecies().getName(),
                pet.getBreed(),
                pet.getBirthDate(),
                pet.getAdoptedDate(),
                pet.getPassedDate(),
                pet.getStatus());
    }
}
