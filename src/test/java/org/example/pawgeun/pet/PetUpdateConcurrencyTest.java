package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.member.repository.MemberRepository;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.dto.PetUpdateRequest;
import org.example.pawgeun.pet.repository.PetRepository;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.example.pawgeun.pet.repository.SpeciesRepository;
import org.example.pawgeun.pet.service.PetService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 수정(PATCH)이 삭제·다른 수정과 겹칠 때의 동작. PetTraitConcurrencyTest와 같은 방식으로,
 * A를 커밋 직전에 멈춰 세운 사이 B를 보내 순서를 강제한다(09강).
 */
@SpringBootTest
@AutoConfigureMockMvc // 다른 통합 테스트와 같은 스프링 컨텍스트를 재사용하기 위한 설정
class PetUpdateConcurrencyTest {

    @Autowired PetService petService;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired MemberRepository memberRepository;
    @Autowired SpeciesRepository speciesRepository;
    @Autowired PetRepository petRepository;
    @Autowired PetTraitRepository petTraitRepository;

    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private Long memberId;
    private Long petId;

    @BeforeEach
    void setUp() {
        clean();
        Member member = memberRepository.save(Member.builder()
                .email("update-lock@test.com").passwordHash("hash").nickname("보호자").build());
        Pet pet = petRepository.save(new Pet(member, speciesRepository.findByCode("DOG").orElseThrow(),
                "뭉치", "진돗개", null, null, null, LocalDate.of(2026, 1, 1)));
        memberId = member.getId();
        petId = pet.getId();
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
        clean();
    }

    private void clean() {
        petTraitRepository.deleteAllInBatch();
        petRepository.deleteAllInBatch();
        memberRepository.deleteAllInBatch();
    }

    @Test
    void 삭제가_끝나기_전의_수정은_기다렸다가_404를_받는다() throws Exception {
        CountDownLatch aDeleted = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // A: 삭제까지 마치고 커밋 직전에 멈춘다. 반려동물 행의 잠금은 커밋 때까지 쥐고 있다.
        Future<?> a = pool.submit(() -> transaction.executeWithoutResult(status -> {
            petService.delete(memberId, petId);
            aDeleted.countDown();
            await(releaseA);
        }));
        assertThat(aDeleted.await(5, TimeUnit.SECONDS)).isTrue();

        // B: 같은 반려동물의 수정. 잠금이 없다면 지금 읽어서 곧 UPDATE 0행(500)으로 끝난다. 잠금이 있으니 기다린다.
        Future<?> b = pool.submit(() -> petService.update(memberId, petId, rename("몽이")));
        assertThatThrownBy(() -> b.get(500, TimeUnit.MILLISECONDS))
                .as("수정은 삭제가 끝날 때까지 기다려야 한다")
                .isInstanceOf(TimeoutException.class);

        releaseA.countDown();
        a.get(5, TimeUnit.SECONDS);

        // 삭제가 커밋된 뒤에 깨어난 수정은 반려동물을 찾지 못한다 → 500이 아니라 404
        assertThatThrownBy(() -> b.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PET_NOT_FOUND));
        assertThat(petRepository.count()).isZero();
    }

    @Test
    void 두_수정이_겹쳐도_서로의_변경을_덮어쓰지_않는다() throws Exception {
        CountDownLatch aUpdated = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // A: 이름만 바꾸고 커밋 직전에 멈춘다.
        Future<?> a = pool.submit(() -> transaction.executeWithoutResult(status -> {
            petService.update(memberId, petId, rename("몽이"));
            aUpdated.countDown();
            await(releaseA);
        }));
        assertThat(aUpdated.await(5, TimeUnit.SECONDS)).isTrue();

        // B: 품종만 바꾼다. 잠금이 있으면 A가 끝난 뒤에 반려동물을 읽으므로 A의 새 이름을 본다.
        Future<?> b = pool.submit(() -> petService.update(memberId, petId,
                new PetUpdateRequest(null, "믹스", null, null, null, null)));
        assertThatThrownBy(() -> b.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

        releaseA.countDown();
        a.get(5, TimeUnit.SECONDS);
        b.get(5, TimeUnit.SECONDS);

        Pet saved = petRepository.findById(petId).orElseThrow();
        assertThat(saved.getName()).as("A의 변경").isEqualTo("몽이");
        assertThat(saved.getBreed()).as("B의 변경").isEqualTo("믹스");
    }

    private static PetUpdateRequest rename(String name) {
        return new PetUpdateRequest(name, null, null, null, null, null);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("테스트가 A를 풀어 주지 않았다");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
