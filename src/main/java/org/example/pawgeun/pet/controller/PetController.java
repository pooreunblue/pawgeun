package org.example.pawgeun.pet.controller;

import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.pet.dto.PetCreateRequest;
import org.example.pawgeun.pet.dto.PetResponse;
import org.example.pawgeun.pet.dto.PetUpdateRequest;
import org.example.pawgeun.pet.service.PetService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 회원 id는 언제나 토큰(@AuthenticationPrincipal)에서 꺼낸다. 요청 본문이나 주소로 받지 않는다. */
@RestController
@RequestMapping("/api/pets")
@RequiredArgsConstructor
public class PetController {

    private final PetService petService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PetResponse register(@AuthenticationPrincipal Long memberId,
                                @Valid @RequestBody PetCreateRequest request) {
        return PetResponse.from(petService.register(memberId, request));
    }

    @GetMapping
    public List<PetResponse> myPets(@AuthenticationPrincipal Long memberId) {
        return petService.getMyPets(memberId).stream().map(PetResponse::from).toList();
    }

    @GetMapping("/{petId}")
    public PetResponse detail(@AuthenticationPrincipal Long memberId, @PathVariable Long petId) {
        return PetResponse.from(petService.getOwnedPet(memberId, petId));
    }

    @PatchMapping("/{petId}")
    public PetResponse update(@AuthenticationPrincipal Long memberId, @PathVariable Long petId,
                              @Valid @RequestBody PetUpdateRequest request) {
        return PetResponse.from(petService.update(memberId, petId, request));
    }

    @DeleteMapping("/{petId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Long memberId, @PathVariable Long petId) {
        petService.delete(memberId, petId);
        return ResponseEntity.noContent().build();
    }
}
