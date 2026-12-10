package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.IntStream;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.member.repository.MemberRepository;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.domain.TraitCategory;
import org.example.pawgeun.pet.dto.PetTraitsRequest;
import org.example.pawgeun.pet.repository.PetRepository;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.example.pawgeun.pet.repository.SpeciesRepository;
import org.example.pawgeun.pet.service.PetTraitService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 같은 반려동물의 습관을 두 요청이 동시에 교체할 때, 두 목록이 합쳐져 저장되지 않는지 확인한다.
 *
 * 스레드 두 개를 "그냥 동시에" 돌리면 겹칠 때도 있고 안 겹칠 때도 있어 테스트가 운에 맡겨진다.
 * 그래서 CountDownLatch로 순서를 강제한다. A가 교체를 마치고 커밋하기 직전에 멈춰 있는 동안 B를 보낸다.
 * 이 순간이 잠금이 없을 때 데이터가 꼬이는 바로 그 틈이다.
 */
@SpringBootTest
@AutoConfigureMockMvc // MockMvc는 쓰지 않지만, 다른 통합 테스트와 설정을 맞춰 같은 스프링 컨텍스트(같은 H2)를 재사용한다
class PetTraitConcurrencyTest {

    @Autowired PetTraitService petTraitService;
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
                .email("lock@test.com").passwordHash("hash").nickname("보호자").build());
        Pet pet = petRepository.save(new Pet(member, speciesRepository.findByCode("DOG").orElseThrow(),
                "뭉치", null, null, null, null, LocalDate.of(2026, 1, 1)));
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
    void 같은_반려동물의_습관_교체는_차례로_실행되어_마지막_목록만_남는다() throws Exception {
        CountDownLatch aReplaced = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        // A: 바깥 트랜잭션 안에서 교체한다. replaceTraits는 이 트랜잭션에 참여하므로(REQUIRED),
        //    바깥이 커밋할 때까지 잠금도, 새로 넣은 5개도 커밋되지 않은 채로 남는다.
        Future<?> a = pool.submit(() -> transaction.executeWithoutResult(status -> {
            petTraitService.replaceTraits(memberId, petId, items("A", 5));
            aReplaced.countDown();
            await(releaseA);
        }));
        assertThat(aReplaced.await(5, TimeUnit.SECONDS)).isTrue();

        // B: A가 커밋하기 전에 같은 반려동물을 교체한다. Pet 행이 잠겨 있으니 기다려야 한다.
        Future<?> b = pool.submit(() -> petTraitService.replaceTraits(memberId, petId, items("B", 5)));
        assertThatThrownBy(() -> b.get(500, TimeUnit.MILLISECONDS))
                .as("B는 A가 끝날 때까지 기다려야 한다")
                .isInstanceOf(TimeoutException.class);

        // A 커밋 → B가 잠금을 얻고, 이제 보이는 A의 5개를 지운 뒤 자기 5개를 넣는다.
        releaseA.countDown();
        a.get(5, TimeUnit.SECONDS);
        b.get(5, TimeUnit.SECONDS);

        List<PetTrait> traits = petTraitRepository.findAllByPetIdOrderByIdAsc(petId);
        assertThat(traits).hasSize(5);
        assertThat(traits).allMatch(t -> t.getContent().startsWith("B"));
    }

    private static List<PetTraitsRequest.Item> items(String prefix, int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new PetTraitsRequest.Item(TraitCategory.HABIT, prefix + i))
                .toList();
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
