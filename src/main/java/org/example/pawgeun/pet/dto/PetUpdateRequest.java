package org.example.pawgeun.pet.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.example.pawgeun.global.validation.DomainPreconditions;
import org.example.pawgeun.pet.domain.Pet;

/**
 * 부분 수정. 보내지 않은(null) 필드는 그대로 둔다.
 * - breed: 빈 문자열("")을 보내면 지운다.
 * - passedDate: null로는 지울 수 없다. 이별 날짜를 취소하려면 clearPassedDate: true.
 * 종(species)은 바꿀 수 없다. 이후 단계에서 아바타와 월드가 종에 묶이기 때문이다.
 */
public record PetUpdateRequest(
        // @NotBlank는 null도 거부하므로 쓸 수 없다. "보냈다면 공백만은 안 된다"를 정규식으로 표현한다.
        // \P{javaWhitespace}는 Character.isWhitespace가 아닌 글자다. Pet이 쓰는 strip()과 공백 정의가 같다.
        // (\S는 ASCII 공백만 공백으로 봐서, 전각 공백 "\u3000"이 통과한 뒤 strip()으로 ""이 됐었다.)
        @Size(max = Pet.NAME_MAX_LENGTH) @Pattern(regexp = "(?s).*\\P{javaWhitespace}.*", message = "공백만으로는 이름을 지을 수 없습니다.")
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "이름에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
        String name,

        @Size(max = Pet.BREED_MAX_LENGTH)
        @Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "품종에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
        String breed,

        LocalDate birthDate,
        LocalDate adoptedDate,
        LocalDate passedDate,
        Boolean clearPassedDate
) {

    public boolean shouldClearPassedDate() {
        return Boolean.TRUE.equals(clearPassedDate);
    }
}
