package org.example.pawgeun.pet.service;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.dto.PetTraitsRequest;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PetTraitService {

    private final PetService petService;
    private final PetTraitRepository petTraitRepository;

    public List<PetTrait> getTraits(Long memberId, Long petId) {
        Pet pet = petService.getOwnedPet(memberId, petId);
        return petTraitRepository.findAllByPetIdOrderByIdAsc(pet.getId());
    }

    /**
     * 전체 교체(PUT). 기존 행을 DELETE 한 번으로 지우고 새 목록을 저장한다.
     * 한 트랜잭션이라 중간에 실패하면 지운 것도 되돌아간다.
     */
    @Transactional
    public List<PetTrait> replaceTraits(Long memberId, Long petId, List<PetTraitsRequest.Item> items) {
        Pet pet = petService.getOwnedPet(memberId, petId);
        petTraitRepository.deleteAllByPetId(pet.getId());
        List<PetTrait> traits = items.stream()
                .map(item -> new PetTrait(pet, item.category(), item.content()))
                .toList();
        return petTraitRepository.saveAll(traits);
    }
}
