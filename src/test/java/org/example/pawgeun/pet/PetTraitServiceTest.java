package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.pet.domain.TraitCategory;
import org.example.pawgeun.pet.dto.PetTraitsRequest;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.example.pawgeun.pet.service.PetTraitService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;

/**
 * HTTP를 거치지 않고 서비스를 직접 부른다. 다른 서비스가 PetTraitService를 부르는 경로(2차)에서도
 * 개수 제한이 지켜지는지 확인한다. 요청 DTO의 @Size는 이 경로에서는 실행되지 않는다.
 * 존재하지 않는 petId를 쓴다. 규칙 검사가 반려동물 조회(잠금)보다 먼저라서, 검사에 걸리면 404가 아니라 400이다.
 */
@SpringBootTest
@AutoConfigureMockMvc // 다른 통합 테스트와 같은 스프링 컨텍스트를 재사용하기 위한 설정
class PetTraitServiceTest {

    @Autowired PetTraitService petTraitService;
    @Autowired PetTraitRepository petTraitRepository;

    @Test
    void 목록이_null이면_400() {
        assertThatThrownBy(() -> petTraitService.replaceTraits(1L, 999_999L, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void 서른_개를_넘으면_400이고_서른_개까지는_검사를_통과한다() {
        assertThatThrownBy(() -> petTraitService.replaceTraits(1L, 999_999L, items(31)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("30");
                });

        // 30개는 개수 검사를 통과해서 반려동물 조회까지 간다. 없는 반려동물이므로 404.
        assertThatThrownBy(() -> petTraitService.replaceTraits(1L, 999_999L, items(30)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PET_NOT_FOUND));
        assertThat(petTraitRepository.count()).isZero();
    }

    private static List<PetTraitsRequest.Item> items(int count) {
        List<PetTraitsRequest.Item> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            items.add(new PetTraitsRequest.Item(TraitCategory.HABIT, "습관" + i));
        }
        return items;
    }
}
