package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.pet.domain.Species;
import org.junit.jupiter.api.Test;

class SpeciesTest {

    @Test
    void 종_코드는_앞뒤_공백을_떼고_대문자로_바꾸며_null은_그대로_둔다() {
        assertThat(Species.normalizeCode(" dog ")).isEqualTo("DOG");
        assertThat(Species.normalizeCode(null)).isNull();
    }

    @Test
    void 종_코드에_제어_문자가_있으면_거부한다() {
        for (String bad : new String[] {"DOG\u0000", "DO\nG", "DOG\t", "DOG\u0085"}) {
            assertThatThrownBy(() -> Species.normalizeCode(bad))
                    .as(bad)
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("speciesCode에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")
                    .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
            assertThatThrownBy(() -> new Species(bad, "강아지")).isInstanceOf(BusinessException.class);
        }
    }
}
