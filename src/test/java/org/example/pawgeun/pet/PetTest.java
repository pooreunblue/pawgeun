package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.PetStatus;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.domain.Species;
import org.example.pawgeun.pet.domain.TraitCategory;
import org.junit.jupiter.api.Test;

/**
 * 엔티티 규칙(날짜 검증, 상태 전환)만 확인하는 순수 단위 테스트. 스프링도 DB도 띄우지 않는다.
 * "오늘"을 인자로 받으므로 날짜를 고정해 언제 돌려도 같은 결과가 나온다.
 */
class PetTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
    private static final Species DOG = new Species("DOG", "강아지");
    private static final Member OWNER = Member.builder()
            .email("owner@test.com").passwordHash("hash").nickname("보호자").build();

    private Pet pet(LocalDate birth, LocalDate adopted, LocalDate passed) {
        return new Pet(OWNER, DOG, " 뭉치 ", "", birth, adopted, passed, TODAY);
    }

    @Test
    void 이별_날짜가_없으면_TOGETHER_있으면_PASSED() {
        assertThat(pet(null, null, null).getStatus()).isEqualTo(PetStatus.TOGETHER);
        assertThat(pet(null, null, TODAY).getStatus()).isEqualTo(PetStatus.PASSED);
    }

    @Test
    void 이름은_앞뒤_공백을_떼고_빈_품종은_null로_저장한다() {
        Pet pet = pet(null, null, null);

        assertThat(pet.getName()).isEqualTo("뭉치");
        assertThat(pet.getBreed()).isNull();
    }

    /** 전각 공백(U+3000)은 strip()이 지우는 공백이다. 지운 결과가 ""이면 저장하지 않는다. */
    @Test
    void 공백만_있는_이름은_유니코드_공백이라도_거부한다() {
        assertThatThrownBy(() -> new Pet(OWNER, DOG, "\u3000", null, null, null, null, TODAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("name");

        Pet pet = pet(null, null, null);
        assertThatThrownBy(() -> pet.update("\u3000 \t", null, null, null, null, false, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThat(pet.getName()).isEqualTo("뭉치");
    }

    @Test
    void 습관_내용도_공백만으로는_만들_수_없다() {
        Pet pet = pet(null, null, null);

        assertThatThrownBy(() -> new PetTrait(pet, TraitCategory.HABIT, "\u3000"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("content");
        assertThat(new PetTrait(pet, TraitCategory.HABIT, "\u3000코골이 ").getContent()).isEqualTo("코골이");
    }

    @Test
    void 습관_내용에_제어_문자가_있으면_거부하고_중간_공백은_허용한다() {
        Pet pet = pet(null, null, null);

        for (String bad : new String[] {"코골이\n", "코\t골이", "a\u0000b", "a\u0085b"}) {
            assertThatThrownBy(() -> new PetTrait(pet, TraitCategory.HABIT, bad))
                    .as(bad)
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("content에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.");
        }
        assertThat(new PetTrait(pet, TraitCategory.HABIT, "코를 골며 잔다 \uD83D\uDC36").getContent())
                .isEqualTo("코를 골며 잔다 \uD83D\uDC36");
    }

    @Test
    void 이름_품종_습관_내용은_경계값까지_허용하고_넘으면_거부한다() {
        Pet pet = pet(null, null, null);

        // 이름 20자, 품종 30자는 허용. 21자, 31자는 거부(생성과 수정 모두)
        assertThat(new Pet(OWNER, DOG, "가".repeat(Pet.NAME_MAX_LENGTH), "나".repeat(Pet.BREED_MAX_LENGTH),
                null, null, null, TODAY).getName()).hasSize(20);
        assertThatThrownBy(() -> new Pet(OWNER, DOG, "가".repeat(21), null, null, null, null, TODAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("name");
        assertThatThrownBy(() -> new Pet(OWNER, DOG, "뭉치", "나".repeat(31), null, null, null, TODAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("breed");
        assertThatThrownBy(() -> pet.update("가".repeat(21), null, null, null, null, false, TODAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("name");
        assertThatThrownBy(() -> pet.update(null, "나".repeat(31), null, null, null, false, TODAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("breed");
        assertThat(pet.getName()).isEqualTo("뭉치");

        // 길이는 앞뒤 공백을 뗀 값으로 센다
        assertThat(new Pet(OWNER, DOG, " " + "가".repeat(20) + " ", null, null, null, null, TODAY).getName()).hasSize(20);

        // 습관 내용 200자는 허용, 201자는 거부
        assertThat(new PetTrait(pet, TraitCategory.HABIT, "가".repeat(PetTrait.MAX_CONTENT_LENGTH)).getContent()).hasSize(200);
        assertThatThrownBy(() -> new PetTrait(pet, TraitCategory.HABIT, "가".repeat(201)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("content");
    }

    @Test
    void 미래_날짜는_거부한다() {
        assertThatThrownBy(() -> pet(TODAY.plusDays(1), null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("birthDate");
    }

    @Test
    void 오늘은_허용한다() {
        Pet pet = pet(TODAY, TODAY, TODAY);

        assertThat(pet.getPassedDate()).isEqualTo(TODAY);
    }

    @Test
    void 입양일이_생일보다_앞서면_거부한다() {
        assertThatThrownBy(() -> pet(LocalDate.of(2020, 5, 1), LocalDate.of(2020, 4, 30), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("adoptedDate");
    }

    @Test
    void 이별_날짜가_입양일보다_앞서면_거부한다() {
        assertThatThrownBy(() -> pet(null, LocalDate.of(2020, 5, 1), LocalDate.of(2020, 4, 30)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("passedDate");
    }

    @Test
    void 이별_날짜를_넣으면_PASSED_취소하면_TOGETHER() {
        Pet pet = pet(LocalDate.of(2015, 1, 1), null, null);

        pet.update(null, null, null, null, LocalDate.of(2026, 1, 1), false, TODAY);
        assertThat(pet.getStatus()).isEqualTo(PetStatus.PASSED);

        pet.update(null, null, null, null, null, true, TODAY);
        assertThat(pet.getStatus()).isEqualTo(PetStatus.TOGETHER);
        assertThat(pet.getPassedDate()).isNull();
    }

    @Test
    void 보내지_않은_필드는_그대로_둔다() {
        Pet pet = new Pet(OWNER, DOG, "뭉치", "진돗개", LocalDate.of(2015, 1, 1), null, null, TODAY);

        pet.update("몽이", null, null, null, null, false, TODAY);

        assertThat(pet.getName()).isEqualTo("몽이");
        assertThat(pet.getBreed()).isEqualTo("진돗개");
        assertThat(pet.getBirthDate()).isEqualTo(LocalDate.of(2015, 1, 1));
    }

    @Test
    void 수정_후의_날짜_조합도_검증한다() {
        Pet pet = pet(null, LocalDate.of(2020, 5, 1), null);

        // 생일만 보냈지만, 기존 입양일보다 늦으므로 거부해야 한다.
        assertThatThrownBy(() -> pet.update(null, null, LocalDate.of(2021, 1, 1), null, null, false, TODAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("adoptedDate");
    }

    @Test
    void 이별_날짜와_취소_플래그를_함께_보내면_거부한다() {
        Pet pet = pet(null, null, null);

        assertThatThrownBy(() -> pet.update(null, null, null, null, TODAY, true, TODAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("clearPassedDate");
    }

    @Test
    void 서버가_넣는_연관관계가_null이면_서버_버그로_본다() {
        // 400(BusinessException)이 아니라 NullPointerException → 500과 오류 로그. 클라이언트 잘못이 아니기 때문이다.
        assertThatThrownBy(() -> new Pet(null, DOG, "뭉치", null, null, null, null, TODAY))
                .isInstanceOf(NullPointerException.class).hasMessage("member");
        assertThatThrownBy(() -> new Pet(OWNER, null, "뭉치", null, null, null, null, TODAY))
                .isInstanceOf(NullPointerException.class).hasMessage("species");
        assertThatThrownBy(() -> new PetTrait(null, TraitCategory.HABIT, "산책"))
                .isInstanceOf(NullPointerException.class).hasMessage("pet");
    }

    @Test
    void 습관의_category는_클라이언트_입력이라_null이면_400이다() {
        Pet pet = pet(null, null, null);

        assertThatThrownBy(() -> new PetTrait(pet, null, "산책"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("category는 비어 있을 수 없습니다.")
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
    }

    @Test
    void 종_코드는_앞뒤_공백을_떼고_대문자로_맞춘다() {
        assertThat(Species.normalizeCode(" dog ")).isEqualTo("DOG");
        assertThat(Species.normalizeCode("Dog")).isEqualTo("DOG");
        assertThat(Species.normalizeCode(null)).isNull();
        assertThat(new Species("cat", "고양이").getCode()).isEqualTo("CAT");
    }

    @Test
    void 이름과_품종에_제어_문자가_있으면_거부하고_중간_공백은_허용한다() {
        Pet pet = pet(null, null, null);
        assertThatThrownBy(() -> new Pet(OWNER, DOG, "코코\n", null, null, null, null, TODAY))
                .isInstanceOf(BusinessException.class).hasMessage("name에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.");
        assertThatThrownBy(() -> new Pet(OWNER, DOG, "코코", "푸들\t", null, null, null, TODAY))
                .isInstanceOf(BusinessException.class).hasMessage("breed에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.");
        assertThatThrownBy(() -> pet.update("a\u0085b", null, null, null, null, false, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> pet.update(null, "a\nb", null, null, null, false, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThat(new Pet(OWNER, DOG, "코코 두번째", "토이 푸들", null, null, null, TODAY).getName())
                .isEqualTo("코코 두번째");
    }

    @Test
    void today가_null이면_서버_버그이므로_NullPointerException() {
        Pet pet = pet(null, null, null);
        assertThatThrownBy(() -> new Pet(OWNER, DOG, "뭉치", null, null, null, null, null))
                .isInstanceOf(NullPointerException.class).hasMessage("today");
        assertThatThrownBy(() -> pet.update("새이름", null, null, null, null, false, null))
                .isInstanceOf(NullPointerException.class).hasMessage("today");
    }

    @Test
    void 수정이_검증에_실패하면_객체는_하나도_바뀌지_않는다() {
        Pet pet = new Pet(OWNER, DOG, "뭉치", "진돗개", LocalDate.of(2020, 1, 1), LocalDate.of(2021, 1, 1), null, TODAY);

        // 이름·품종은 정상이지만 날짜가 위반: 미래 생일 / 입양일이 생일보다 앞섬 / 이별일이 입양일보다 앞섬
        assertThatThrownBy(() -> pet.update("새이름", "푸들", TODAY.plusDays(1), null, null, false, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> pet.update("새이름", "푸들", null, LocalDate.of(2019, 1, 1), null, false, TODAY))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> pet.update("새이름", "푸들", null, null, LocalDate.of(2020, 6, 1), false, TODAY))
                .isInstanceOf(BusinessException.class);
        // 이름은 정상이고 품종이 위반: 이름도 바뀌면 안 된다
        assertThatThrownBy(() -> pet.update("새이름", "나".repeat(31), null, null, null, false, TODAY))
                .isInstanceOf(BusinessException.class);

        assertThat(pet.getName()).isEqualTo("뭉치");
        assertThat(pet.getBreed()).isEqualTo("진돗개");
        assertThat(pet.getBirthDate()).isEqualTo(LocalDate.of(2020, 1, 1));
        assertThat(pet.getAdoptedDate()).isEqualTo(LocalDate.of(2021, 1, 1));
        assertThat(pet.getPassedDate()).isNull();
        assertThat(pet.getStatus()).isEqualTo(PetStatus.TOGETHER);
    }
}
