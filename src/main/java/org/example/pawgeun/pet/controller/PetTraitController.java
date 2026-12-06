package org.example.pawgeun.pet.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.pawgeun.pet.dto.PetTraitsRequest;
import org.example.pawgeun.pet.dto.PetTraitsResponse;
import org.example.pawgeun.pet.service.PetTraitService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/pets/{petId}/traits")
@RequiredArgsConstructor
public class PetTraitController {

    private final PetTraitService petTraitService;

    @GetMapping
    public PetTraitsResponse get(@AuthenticationPrincipal Long memberId, @PathVariable Long petId) {
        return PetTraitsResponse.from(petTraitService.getTraits(memberId, petId));
    }

    @PutMapping
    public PetTraitsResponse replace(@AuthenticationPrincipal Long memberId, @PathVariable Long petId,
                                     @Valid @RequestBody PetTraitsRequest request) {
        return PetTraitsResponse.from(petTraitService.replaceTraits(memberId, petId, request.traits()));
    }
}
