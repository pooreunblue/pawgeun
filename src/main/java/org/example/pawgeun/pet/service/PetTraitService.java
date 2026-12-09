package org.example.pawgeun.pet.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.dto.PetTraitsRequest;
import org.example.pawgeun.pet.dto.PetTraitsResponse;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PetTraitService {

    private final PetService petService;
    private final PetTraitRepository petTraitRepository;

    /** 반려동물 엔티티는 필요 없다. 소유권만 확인하고 습관을 읽는다. */
    public PetTraitsResponse getTraits(Long memberId, Long petId) {
        petService.verifyOwnership(memberId, petId);
        return PetTraitsResponse.from(petTraitRepository.findAllByPetIdOrderByIdAsc(petId));
    }

    /**
     * 전체 교체(PUT). 기존 행을 DELETE 한 번으로 지우고 새 목록을 저장한다.
     * 한 트랜잭션이라 중간에 실패하면 지운 것도 되돌아간다.
     *
     * 반려동물 행을 먼저 잠근다. 잠그지 않으면 같은 반려동물에 교체 요청 둘이 겹칠 때,
     * 서로 상대의 커밋 전 INSERT를 보지 못해 지우지 못하고 두 목록이 합쳐져 저장된다(30개 제한도 넘을 수 있다).
     */
    @Transactional
    public PetTraitsResponse replaceTraits(Long memberId, Long petId, List<PetTraitsRequest.Item> items) {
        // 목록 규칙은 목록을 아는 여기서 확인한다(엔티티는 한 줄씩만 안다). 거절할 요청은 잠그기 전에 거절한다.
        if (items == null || items.size() > PetTrait.MAX_COUNT) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    "습관·성격은 최대 " + PetTrait.MAX_COUNT + "개까지 등록할 수 있습니다.");
        }
        Pet pet = petService.getOwnedPetForUpdate(memberId, petId);
        petTraitRepository.deleteAllByPetId(pet.getId());
        List<PetTrait> traits = items.stream()
                .map(item -> new PetTrait(pet, item.category(), item.content()))
                .toList();
        return PetTraitsResponse.from(petTraitRepository.saveAll(traits));
    }
}
