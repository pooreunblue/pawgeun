package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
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
import org.example.pawgeun.member.service.MemberService;
import org.example.pawgeun.pet.domain.Pet;
import org.example.pawgeun.pet.domain.PetTrait;
import org.example.pawgeun.pet.domain.TraitCategory;
import org.example.pawgeun.pet.dto.PetCreateRequest;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 회원 탈퇴가 반려동물 작업과 겹칠 때(15강). 잠금 순서를 "회원 → 반려동물 → 습관"으로 맞췄는지 확인한다.
 * 한쪽을 커밋 직전(또는 잠금 직후)에 멈춰 세운 사이 다른 쪽을 보내 순서를 강제한다(09강과 같은 방식).
 */
@SpringBootTest
@AutoConfigureMockMvc // 다른 통합 테스트와 같은 스프링 컨텍스트를 재사용하기 위한 설정
class MemberWithdrawalConcurrencyTest {

    @Autowired MemberService memberService;
    @Autowired PetService petService;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired MemberRepository memberRepository;
    @Autowired SpeciesRepository speciesRepository;
    @Autowired PetRepository petRepository;
    @Autowired PetTraitRepository petTraitRepository;
    @Autowired MockMvc mockMvc;

    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private TransactionTemplate transaction;
    private Long memberId;
    private Long petId;

    @BeforeEach
    void setUp() {
        clean();
        transaction = new TransactionTemplate(transactionManager);
        Member member = memberRepository.save(Member.builder()
                .email("withdraw@test.com").passwordHash("hash").nickname("보호자").build());
        Pet pet = petRepository.save(new Pet(member, speciesRepository.findByCode("DOG").orElseThrow(),
                "뭉치", null, null, null, null, LocalDate.of(2026, 1, 1)));
        petTraitRepository.save(new PetTrait(pet, TraitCategory.HABIT, "산책을 좋아한다"));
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
    void 탈퇴가_끝나기_전의_등록은_기다렸다가_회원_없음을_받는다() throws Exception {
        CountDownLatch aDeleted = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);

        // A: 탈퇴를 마치고 커밋 직전에 멈춘다. 회원 DELETE는 커밋 직전 flush 때 나가므로 아직 DB에 가지 않았다.
        Future<?> a = pool.submit(() -> transaction.executeWithoutResult(status -> {
            memberService.delete(memberId);
            aDeleted.countDown();
            await(releaseA);
        }));
        assertThat(aDeleted.await(5, TimeUnit.SECONDS)).isTrue();

        // B: 같은 회원의 등록. 회원 행을 잠그지 않으면 바로 성공하고, A가 커밋할 때 외래키 위반으로 A가 실패한다(12강 순서 2).
        Future<?> b = pool.submit(() -> petService.register(memberId, newPet("콩이")));
        assertThatThrownBy(() -> b.get(500, TimeUnit.MILLISECONDS))
                .as("등록은 탈퇴가 끝날 때까지 기다려야 한다")
                .isInstanceOf(TimeoutException.class);

        releaseA.countDown();
        a.get(5, TimeUnit.SECONDS);

        assertThatThrownBy(() -> b.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MEMBER_NOT_FOUND));
        assertNothingLeft();
    }

    @Test
    void 등록이_끝나기_전의_탈퇴는_기다렸다가_새_반려동물까지_지운다() throws Exception {
        CountDownLatch bRegistered = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);

        // B: 등록을 마치고 커밋 직전에 멈춘다. 새 반려동물은 다른 트랜잭션에 아직 보이지 않는다.
        Future<?> b = pool.submit(() -> transaction.executeWithoutResult(status -> {
            petService.register(memberId, newPet("콩이"));
            bRegistered.countDown();
            await(releaseB);
        }));
        assertThat(bRegistered.await(5, TimeUnit.SECONDS)).isTrue();

        // A: 탈퇴. 회원 행을 잠그지 않으면 B의 새 반려동물을 보지 못하고 지나쳐, 회원을 지울 때 외래키 위반으로 실패한다(12강 순서 1).
        Future<?> a = pool.submit(() -> memberService.delete(memberId));
        assertThatThrownBy(() -> a.get(500, TimeUnit.MILLISECONDS))
                .as("탈퇴는 등록이 끝날 때까지 기다려야 한다")
                .isInstanceOf(TimeoutException.class);

        releaseB.countDown();
        b.get(5, TimeUnit.SECONDS);
        a.get(5, TimeUnit.SECONDS); // 탈퇴는 성공한다

        assertNothingLeft();
    }

    @Test
    void 반려동물_삭제가_잠근_사이의_탈퇴는_데드락_없이_둘_다_끝난다() throws Exception {
        CountDownLatch bLocked = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);

        // B: PetService.delete와 같은 순서(반려동물 잠금 → 습관 삭제 → 반려동물 삭제)를, 잠근 직후에 멈출 수 있게 풀어 썼다.
        Future<?> b = pool.submit(() -> transaction.executeWithoutResult(status -> {
            Pet pet = petService.getOwnedPetForUpdate(memberId, petId);
            bLocked.countDown();
            await(releaseB);
            petTraitRepository.deleteAllByPetId(pet.getId());
            petRepository.delete(pet);
        }));
        assertThat(bLocked.await(5, TimeUnit.SECONDS)).isTrue();

        // A: 탈퇴. 습관을 먼저 지우면(습관 행 잠금) B가 습관을 지우려 할 때 서로를 기다린다(데드락).
        // 반려동물부터 잠그면 A는 습관에 손대기 전에 B를 기다린다.
        Future<?> a = pool.submit(() -> memberService.delete(memberId));
        assertThatThrownBy(() -> a.get(500, TimeUnit.MILLISECONDS))
                .as("탈퇴는 반려동물 잠금에서 기다려야 한다")
                .isInstanceOf(TimeoutException.class);

        releaseB.countDown();
        b.get(5, TimeUnit.SECONDS);
        a.get(5, TimeUnit.SECONDS);

        assertNothingLeft();
    }

    @Test
    void 잠금을_3초_넘게_기다리면_409를_받는다() throws Exception {
        String token = tokenOf("lock-timeout@test.com");
        long myPetId = registerPet(token);
        Long myMemberId = memberRepository.findByEmail("lock-timeout@test.com").orElseThrow().getId();
        CountDownLatch aLocked = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);

        // A: 반려동물을 잠근 채 놓지 않는다.
        Future<?> a = pool.submit(() -> transaction.executeWithoutResult(status -> {
            petService.getOwnedPetForUpdate(myMemberId, myPetId);
            aLocked.countDown();
            await(releaseA);
        }));
        assertThat(aLocked.await(5, TimeUnit.SECONDS)).isTrue();

        long start = System.nanoTime();
        try {
            mockMvc.perform(patch("/api/pets/" + myPetId)
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"몽이\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONCURRENT_REQUEST"));
        } finally {
            releaseA.countDown();
        }
        long waitedMillis = (System.nanoTime() - start) / 1_000_000;
        a.get(5, TimeUnit.SECONDS);

        assertThat(waitedMillis).as("타임아웃(3초)까지는 기다린다").isGreaterThanOrEqualTo(2_500);
        assertThat(petRepository.findById(myPetId).orElseThrow().getName()).isEqualTo("뭉치");
    }

    // ---------- 도우미 ----------

    private void assertNothingLeft() {
        assertThat(memberRepository.findById(memberId)).isEmpty();
        assertThat(petRepository.count()).isZero();
        assertThat(petTraitRepository.count()).isZero();
    }

    private static PetCreateRequest newPet(String name) {
        return new PetCreateRequest(name, "DOG", null, null, null, null);
    }

    private String tokenOf(String email) throws Exception {
        mockMvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password1","nickname":"보호자"}""".formatted(email)))
                .andExpect(status().isCreated());
        String body = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password1"}""".formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private long registerPet(String token) throws Exception {
        String body = mockMvc.perform(post("/api/pets")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"뭉치\",\"speciesCode\":\"DOG\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch 대기 시간 초과");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
