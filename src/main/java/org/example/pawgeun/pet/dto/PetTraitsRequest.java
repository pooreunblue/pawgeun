package org.example.pawgeun.pet.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.domain.TraitCategory;

/**
 * 습관·성격 전체 교체. 보낸 목록이 곧 새 상태다. 빈 목록([])을 보내면 모두 지운다.
 * 7단계 대화 프롬프트의 재료가 되므로 개수와 길이를 제한한다(비용 통제).
 */
public record PetTraitsRequest(
        @NotNull @Size(max = PetTrait.MAX_COUNT)
        List<@NotNull @Valid Item> traits
) {

    public record Item(
            // 목록에 없는 값("CUTE" 등)은 JSON 변환 단계에서 실패해 400 INVALID_INPUT이 된다.
            @NotNull
            TraitCategory category,

            @NotBlank @Size(max = PetTrait.MAX_CONTENT_LENGTH)
            String content
    ) {
    }
}
