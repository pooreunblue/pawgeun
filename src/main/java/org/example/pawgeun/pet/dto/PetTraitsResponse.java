package org.example.pawgeun.pet.dto;

import java.util.List;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.domain.TraitCategory;

/** PUT 요청 본문과 같은 모양이다. 앱은 받은 그대로 고쳐서 다시 보내면 된다. */
public record PetTraitsResponse(List<Item> traits) {

    public record Item(TraitCategory category, String content) {
    }

    public static PetTraitsResponse from(List<PetTrait> traits) {
        return new PetTraitsResponse(traits.stream()
                .map(t -> new Item(t.getCategory(), t.getContent()))
                .toList());
    }
}
