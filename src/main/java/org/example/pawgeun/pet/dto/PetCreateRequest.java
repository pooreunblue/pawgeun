package org.example.pawgeun.pet.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** 날짜 형식은 "2020-03-15". 날짜끼리의 관계(생일 ≤ 입양일 등)는 Pet 엔티티가 검사한다. */
public record PetCreateRequest(
        @NotBlank @Size(max = 20)
        String name,

        /** GET /api/species의 code. 예: "DOG" */
        @NotBlank
        String speciesCode,

        @Size(max = 30)
        String breed,

        LocalDate birthDate,
        LocalDate adoptedDate,
        LocalDate passedDate
) {
}
