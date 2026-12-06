package org.example.pawgeun.pet.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.member.event.MemberDeletedEvent;
import org.example.pawgeun.member.service.MemberService;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.Species;
import org.example.pawgeun.pet.dto.PetCreateRequest;
import org.example.pawgeun.pet.dto.PetUpdateRequest;
import org.example.pawgeun.pet.repository.PetRepository;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.example.pawgeun.pet.repository.SpeciesRepository;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PetService {

    private final PetRepository petRepository;
    private final PetTraitRepository petTraitRepository;
    private final SpeciesRepository speciesRepository;
    private final MemberService memberService;
    private final Clock clock;

    @Transactional
    public Pet register(Long memberId, PetCreateRequest request) {
        // 토큰은 유효하지만 이미 탈퇴한 회원일 수 있다. 확인하지 않으면 외래키 위반(500)이 난다.
        Member owner = memberService.getById(memberId);
        Species species = speciesRepository.findByCode(request.speciesCode())
                .orElseThrow(() -> new BusinessException(ErrorCode.SPECIES_NOT_FOUND));
        Pet pet = new Pet(owner, species, request.name(), request.breed(),
                request.birthDate(), request.adoptedDate(), request.passedDate(), today());
        return petRepository.save(pet);
    }

    public List<Pet> getMyPets(Long memberId) {
        return petRepository.findAllByMemberIdOrderByIdAsc(memberId);
    }

    /**
     * 반려동물에 접근하는 모든 길은 여기를 지난다.
     * 남의 반려동물이든 없는 반려동물이든 똑같이 PET_NOT_FOUND다(존재 여부를 숨긴다).
     * 가족 공유(F15)가 생기면 이 메서드의 조건만 넓히면 된다.
     */
    public Pet getOwnedPet(Long memberId, Long petId) {
        return petRepository.findByIdAndMemberId(petId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PET_NOT_FOUND));
    }

    /** 변경 감지(dirty checking): 엔티티 값만 바꾸면 커밋 때 UPDATE가 나간다. save를 부르지 않는다. */
    @Transactional
    public Pet update(Long memberId, Long petId, PetUpdateRequest request) {
        Pet pet = getOwnedPet(memberId, petId);
        pet.update(request.name(), request.breed(), request.birthDate(), request.adoptedDate(),
                request.passedDate(), request.shouldClearPassedDate(), today());
        return pet;
    }

    @Transactional
    public void delete(Long memberId, Long petId) {
        Pet pet = getOwnedPet(memberId, petId);
        petTraitRepository.deleteAllByPetId(pet.getId()); // 자식부터 지워야 외래키 위반이 없다
        petRepository.delete(pet);
    }

    /**
     * 회원 탈퇴 이벤트. MemberService.delete와 같은 트랜잭션에서 동기로 실행된다.
     * 여기서 예외가 나면 탈퇴 전체가 롤백된다(반쯤 지워진 상태가 남지 않는다).
     */
    @EventListener
    @Transactional
    public void onMemberDeleted(MemberDeletedEvent event) {
        petTraitRepository.deleteAllByMemberId(event.memberId());
        petRepository.deleteAllByMemberId(event.memberId());
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
