package org.example.pawgeun.pet.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.example.pawgeun.global.validation.DomainPreconditions;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.Species;

/** 날짜 형식은 "2020-03-15". 날짜끼리의 관계(생일 ≤ 입양일 등)는 Pet 엔티티가 검사한다. */
public record PetCreateRequest(
        @NotBlank @Size(max = Pet.NAME_MAX_LENGTH)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "이름에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
        String name,

        /** GET /api/species의 code. 예: "DOG" */
        @NotBlank @Size(max = Species.CODE_MAX_LENGTH)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "종 코드에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
        String speciesCode,

        @Size(max = Pet.BREED_MAX_LENGTH)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "품종에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
        String breed,

        LocalDate birthDate,
        LocalDate adoptedDate,
        LocalDate passedDate
) {
}
