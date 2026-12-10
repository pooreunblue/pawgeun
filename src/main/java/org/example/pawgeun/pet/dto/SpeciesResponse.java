package org.example.pawgeun.pet.dto;

import org.example.pawgeun.pet.domain.Species;

public record SpeciesResponse(String code, String name) {

    public static SpeciesResponse from(Species species) {
        return new SpeciesResponse(species.getCode(), species.getName());
    }
}
