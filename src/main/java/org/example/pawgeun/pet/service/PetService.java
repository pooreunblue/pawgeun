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
import org.example.pawgeun.pet.dto.PetResponse;
import org.example.pawgeun.pet.dto.PetUpdateRequest;
import org.example.pawgeun.pet.repository.PetRepository;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.example.pawgeun.pet.repository.SpeciesRepository;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Controller가 부르는 메서드는 트랜잭션 안에서 DTO로 바꿔 돌려준다.
 * 변환할 때 영속성 컨텍스트가 살아 있으므로, Controller는 "무엇을 미리 읽어 뒀는지" 알 필요가 없다.
 */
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
    public PetResponse register(Long memberId, PetCreateRequest request) {
        // 토큰은 유효하지만 이미 탈퇴한 회원일 수 있다. 확인하지 않으면 외래키 위반(500)이 난다.
        // 확인만으로는 "확인 직후 탈퇴"를 막지 못하므로 회원 행을 잠근다. 탈퇴 중이면 끝날 때까지 기다린다(12강, 15강).
        Member owner = memberService.getByIdForUpdate(memberId);
        Species species = speciesRepository.findByCode(Species.normalizeCode(request.speciesCode()))
                .orElseThrow(() -> new BusinessException(ErrorCode.SPECIES_NOT_FOUND));
        Pet pet = new Pet(owner, species, request.name(), request.breed(),
                request.birthDate(), request.adoptedDate(), request.passedDate(), today());
        return PetResponse.from(petRepository.save(pet));
    }

    public List<PetResponse> getMyPets(Long memberId) {
        return petRepository.findAllByMemberIdOrderByIdAsc(memberId).stream()
                .map(PetResponse::from)
                .toList();
    }

    public PetResponse getDetail(Long memberId, Long petId) {
        return PetResponse.from(getOwnedPet(memberId, petId));
    }

    /**
     * 변경 감지(dirty checking): 엔티티 값만 바꾸면 커밋 때 UPDATE가 나간다. save를 부르지 않는다.
     * 삭제·습관 교체와 같은 열쇠(행 잠금)를 쓴다. 잠그지 않으면 읽은 직후 삭제가 커밋될 때
     * UPDATE가 0행이 되어 500이 나고, 두 수정이 겹치면 앞 요청의 변경이 사라진다(09강).
     * 잠금 조회는 species를 조인하지 않으므로 종 이름은 응답을 만들 때 지연 로딩으로 읽는다(쿼리 1회).
     * PostgreSQL + Hibernate에서는 조인해도 종 행이 잠기지 않지만(of p1_0), DB에 따라 다를 수 있어 조인하지 않았다(09강).
     */
    @Transactional
    public PetResponse update(Long memberId, Long petId, PetUpdateRequest request) {
        Pet pet = getOwnedPetForUpdate(memberId, petId);
        pet.update(request.name(), request.breed(), request.birthDate(), request.adoptedDate(),
                request.passedDate(), request.shouldClearPassedDate(), today());
        return PetResponse.from(pet);
    }

    /** 잠그고 지운다. 같은 반려동물의 습관 교체와 겹치면 한쪽이 끝날 때까지 기다린다. */
    @Transactional
    public void delete(Long memberId, Long petId) {
        Pet pet = getOwnedPetForUpdate(memberId, petId);
        petTraitRepository.deleteAllByPetId(pet.getId()); // 자식부터 지워야 외래키 위반이 없다
        petRepository.delete(pet);
    }

    // ---------- 소유권 검사 ----------
    // 반려동물에 접근하는 모든 길은 아래 세 메서드 중 하나를 지난다.
    // 남의 반려동물이든 없는 반려동물이든 똑같이 PET_NOT_FOUND다(존재 여부를 숨긴다).
    // 가족 공유(F15)가 생기면 이 세 메서드의 조건만 넓히면 된다.
    // 엔티티를 돌려주는 메서드는 같은 트랜잭션 안의 다른 서비스가 쓰는 용도다.

    /** species까지 읽는다. 잠그지 않는 조회(상세)용. */
    public Pet getOwnedPet(Long memberId, Long petId) {
        return petRepository.findWithSpeciesByIdAndMemberId(petId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PET_NOT_FOUND));
    }

    /**
     * 행을 잠근다(SELECT ... FOR UPDATE). 잠금은 호출한 트랜잭션이 끝날 때 풀린다.
     * 트랜잭션 밖에서 부르면 잠금이 곧바로 풀려 의미가 없으므로 MANDATORY로 강제한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Pet getOwnedPetForUpdate(Long memberId, Long petId) {
        return petRepository.findByIdAndMemberIdForUpdate(petId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PET_NOT_FOUND));
    }

    /** 엔티티 없이 "내 것인가"만 확인한다. */
    public void verifyOwnership(Long memberId, Long petId) {
        if (!petRepository.existsByIdAndMemberId(petId, memberId)) {
            throw new BusinessException(ErrorCode.PET_NOT_FOUND);
        }
    }

    // ---------- 회원 탈퇴 ----------

    /**
     * 회원 탈퇴 이벤트. MemberService.delete와 같은 트랜잭션에서 동기로 실행된다.
     * 여기서 예외가 나면 탈퇴 전체가 롤백된다(반쯤 지워진 상태가 남지 않는다).
     * MANDATORY: 진행 중인 트랜잭션이 없으면 실행하지 않고 예외를 던진다.
     * 누군가 발행 쪽 트랜잭션을 없애거나 @Async를 붙이면 조용히 따로 커밋되는 대신 바로 실패한다.
     *
     * 습관을 지우기 전에 반려동물 행을 먼저 잠근다. 반려동물 삭제·습관 교체가 "반려동물 잠금 → 습관"
     * 순서로 일하므로, 여기서 습관부터 지우면 서로 반대 순서로 기다리는 데드락이 난다(15강).
     * 회원 행은 MemberService.delete가 이미 잠갔으므로 그사이 이 회원의 반려동물이 새로 생기지 않는다.
     * 그래서 잠근 반려동물과 아래 일괄 삭제가 지우는 반려동물은 같다.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onMemberDeleted(MemberDeletedEvent event) {
        petRepository.lockIdsByMemberId(event.memberId());
        petTraitRepository.deleteAllByMemberId(event.memberId());
        petRepository.deleteAllByMemberId(event.memberId());
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
