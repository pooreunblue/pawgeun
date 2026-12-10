package org.example.pawgeun.pet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.example.pawgeun.global.config.ClockConfig;
import org.example.pawgeun.member.event.MemberDeletedEvent;
import org.example.pawgeun.member.repository.MemberRepository;
import org.example.pawgeun.pet.repository.PetRepository;
import org.example.pawgeun.pet.repository.PetTraitRepository;
import org.example.pawgeun.pet.service.PetService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.IllegalTransactionStateException;

/** 반려동물·습관 API를 필터 체인부터 DB까지 통과시키는 통합 테스트. */
@SpringBootTest
@AutoConfigureMockMvc
class PetApiTest {

    @Autowired MockMvc mockMvc;
    @Autowired MemberRepository memberRepository;
    @Autowired PetRepository petRepository;
    @Autowired PetTraitRepository petTraitRepository;
    @Autowired PetService petService;

    /**
     * 테스트 클래스들이 같은 H2를 공유한다. 회원을 참조하는 행이 남아 있으면
     * 다른 테스트의 memberRepository.deleteAll()이 외래키 위반으로 실패하므로 앞뒤로 정리한다.
     * 자식(습관) → 부모(반려동물) → 회원 순서로 지운다. 종은 기준 데이터라 지우지 않는다.
     */
    @BeforeEach
    @AfterEach
    void clean() {
        petTraitRepository.deleteAllInBatch();
        petRepository.deleteAllInBatch();
        memberRepository.deleteAllInBatch();
    }

    // ---------- 도우미 ----------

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

    private ResultActions call(MockHttpServletRequestBuilder request, String token, String json) throws Exception {
        request.header("Authorization", "Bearer " + token);
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(request);
    }

    private long registerPet(String token, String name) throws Exception {
        String body = call(post("/api/pets"), token, """
                {"name":"%s","speciesCode":"DOG","breed":"진돗개","birthDate":"2015-03-01"}""".formatted(name))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    // ---------- 종 ----------

    @Test
    void 종_목록은_로그인_없이_볼_수_있다() throws Exception {
        mockMvc.perform(get("/api/species"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].code").value("DOG"))
                .andExpect(jsonPath("$[0].name").value("강아지"));
    }

    // ---------- 등록과 조회 ----------

    @Test
    void 등록하면_201과_함께_지내는_중_상태를_받는다() throws Exception {
        String token = tokenOf("a@test.com");

        call(post("/api/pets"), token, """
                {"name":"뭉치","speciesCode":"DOG","birthDate":"2015-03-01","adoptedDate":"2015-05-01"}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("뭉치"))
                .andExpect(jsonPath("$.speciesCode").value("DOG"))
                .andExpect(jsonPath("$.speciesName").value("강아지"))
                .andExpect(jsonPath("$.status").value("TOGETHER"))
                .andExpect(jsonPath("$.member").doesNotExist());
    }

    @Test
    void 토큰_없이_등록하면_401() throws Exception {
        mockMvc.perform(post("/api/pets").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"뭉치\",\"speciesCode\":\"DOG\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 없는_종이면_400_SPECIES_NOT_FOUND() throws Exception {
        String token = tokenOf("a@test.com");

        call(post("/api/pets"), token, "{\"name\":\"뭉치\",\"speciesCode\":\"DRAGON\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SPECIES_NOT_FOUND"));
    }

    @Test
    void 종_코드는_대소문자와_앞뒤_공백을_가리지_않는다() throws Exception {
        String token = tokenOf("a@test.com");

        // PostgreSQL은 대소문자를 구분한다. 정규화하지 않으면 "dog"는 없는 종(400)이 된다.
        call(post("/api/pets"), token, "{\"name\":\"뭉치\",\"speciesCode\":\" dog \"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.speciesCode").value("DOG"));
    }

    @Test
    void 미래의_생일이면_400과_이유를_알려준다() throws Exception {
        String token = tokenOf("a@test.com");
        LocalDate tomorrow = LocalDate.now(ClockConfig.ZONE).plusDays(1);

        call(post("/api/pets"), token, """
                {"name":"뭉치","speciesCode":"DOG","birthDate":"%s"}""".formatted(tomorrow))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("birthDate는 오늘 이후일 수 없습니다."));
    }

    @Test
    void 내_목록에는_내_반려동물만_나온다() throws Exception {
        String mine = tokenOf("a@test.com");
        String other = tokenOf("b@test.com");
        registerPet(mine, "뭉치");
        registerPet(mine, "콩이");
        registerPet(other, "남의개");

        call(get("/api/pets"), mine, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].name").value("뭉치"))
                .andExpect(jsonPath("$[1].name").value("콩이"));
    }

    // ---------- 소유권 ----------

    @Test
    void 남의_반려동물은_조회_수정_삭제_모두_404로_존재를_숨긴다() throws Exception {
        String owner = tokenOf("a@test.com");
        String stranger = tokenOf("b@test.com");
        long petId = registerPet(owner, "뭉치");

        call(get("/api/pets/" + petId), stranger, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PET_NOT_FOUND"));
        call(patch("/api/pets/" + petId), stranger, "{\"name\":\"뺏긴개\"}")
                .andExpect(status().isNotFound());
        call(delete("/api/pets/" + petId), stranger, null)
                .andExpect(status().isNotFound());
        call(put("/api/pets/" + petId + "/traits"), stranger, "{\"traits\":[]}")
                .andExpect(status().isNotFound());

        // 정말 없는 id와 응답이 똑같다
        call(get("/api/pets/999999"), stranger, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PET_NOT_FOUND"));

        // 주인 쪽 데이터는 그대로다
        call(get("/api/pets/" + petId), owner, null)
                .andExpect(jsonPath("$.name").value("뭉치"));
    }

    @Test
    void id_자리에_숫자가_아니면_400() throws Exception {
        String token = tokenOf("a@test.com");

        call(get("/api/pets/abc"), token, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    // ---------- 수정 ----------

    @Test
    void 이별_날짜를_넣으면_PASSED_취소하면_TOGETHER() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        call(patch("/api/pets/" + petId), token, "{\"passedDate\":\"2026-01-10\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PASSED"))
                .andExpect(jsonPath("$.passedDate").value("2026-01-10"))
                .andExpect(jsonPath("$.breed").value("진돗개")); // 보내지 않은 필드는 그대로

        // PATCH 응답은 메모리의 엔티티로 만든다. DB에 실제로 저장됐는지는 다시 조회해야 알 수 있다.
        call(get("/api/pets/" + petId), token, null)
                .andExpect(jsonPath("$.status").value("PASSED"))
                .andExpect(jsonPath("$.passedDate").value("2026-01-10"));

        call(patch("/api/pets/" + petId), token, "{\"clearPassedDate\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TOGETHER"))
                .andExpect(jsonPath("$.passedDate").doesNotExist());

        call(get("/api/pets/" + petId), token, null)
                .andExpect(jsonPath("$.status").value("TOGETHER"))
                .andExpect(jsonPath("$.passedDate").doesNotExist());
    }

    @Test
    void 이별_날짜와_취소를_함께_보내면_400() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        call(patch("/api/pets/" + petId), token, "{\"passedDate\":\"2026-01-10\",\"clearPassedDate\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void 검증에_실패한_수정은_DB에_반영되지_않는다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치"); // 생일 2015-03-01

        // 이름은 정상이지만 이별 날짜가 생일보다 앞선다 → 요청 전체가 실패해야 한다
        call(patch("/api/pets/" + petId), token, "{\"name\":\"몽이\",\"passedDate\":\"2014-01-01\"}")
                .andExpect(status().isBadRequest());

        call(get("/api/pets/" + petId), token, null)
                .andExpect(jsonPath("$.name").value("뭉치"))
                .andExpect(jsonPath("$.status").value("TOGETHER"));
    }

    @Test
    void 공백만_있는_이름으로는_수정할_수_없다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        call(patch("/api/pets/" + petId), token, "{\"name\":\"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    /** 전각 공백(U+3000)은 \S 기준으로는 "공백이 아닌 글자"라 예전 정규식을 통과한 뒤 ""로 저장됐다. */
    @Test
    void 전각_공백만_있는_이름으로도_수정할_수_없다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        call(patch("/api/pets/" + petId), token, "{\"name\":\"\\u3000\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        call(get("/api/pets/" + petId), token, null)
                .andExpect(jsonPath("$.name").value("뭉치"));
    }

    /** 줄바꿈·탭 같은 제어 문자는 DTO 단계(메시지가 "필드: ..." 모양)에서 막힌다. 끝에 붙은 것도 마찬가지다. */
    @Test
    void 이름과_품종에_제어_문자가_있으면_등록과_수정_모두_검증_단계에서_막는다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        String[] badNames = {"코코\\n두번째", "코코\\t", "코코\\n", "a\\u0085b"};
        for (String bad : badNames) {
            call(post("/api/pets"), token, "{\"name\":\"" + bad + "\",\"speciesCode\":\"DOG\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.message").value(startsWith("name: ")));
            call(patch("/api/pets/" + petId), token, "{\"name\":\"" + bad + "\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value(startsWith("name: ")));
        }
        call(post("/api/pets"), token, "{\"name\":\"코코\",\"breed\":\"푸들\\n\",\"speciesCode\":\"DOG\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(startsWith("breed: ")));
        call(patch("/api/pets/" + petId), token, "{\"breed\":\"푸들\\t\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(startsWith("breed: ")));

        call(get("/api/pets/" + petId), token, null)
                .andExpect(jsonPath("$.name").value("뭉치"))
                .andExpect(jsonPath("$.breed").value("진돗개"));
        assertThat(petRepository.count()).isEqualTo(1);
    }

    @Test
    void 이름_중간의_일반_공백은_허용한다() throws Exception {
        String token = tokenOf("a@test.com");
        call(post("/api/pets"), token, "{\"name\":\"코코 두번째\",\"speciesCode\":\"DOG\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("코코 두번째"));
    }

    /**
     * 등록·습관의 @NotBlank가 전각 공백을 막는다는 증거. 오류 응답은 code와 message 하나뿐이라,
     * "어디서 막혔나"는 메시지 모양으로 안다. 검증(Bean Validation)이 막으면 "필드: 메시지",
     * 엔티티까지 가서 막히면 "필드는 비어 있을 수 없습니다."다. 여기서는 앞쪽이어야 한다.
     */
    @Test
    void 전각_공백만_있는_이름으로_등록하면_검증_단계에서_막는다() throws Exception {
        String token = tokenOf("a@test.com");

        call(post("/api/pets"), token, "{\"name\":\"\\u3000\",\"speciesCode\":\"DOG\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith("name: ")));
        assertThat(petRepository.count()).isZero();
    }

    @Test
    void 전각_공백만_있는_습관_내용도_검증_단계에서_막는다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        call(put("/api/pets/" + petId + "/traits"), token,
                "{\"traits\":[{\"category\":\"HABIT\",\"content\":\"\\u3000\"}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith("traits[0].content: ")));
        assertThat(petTraitRepository.count()).isZero();
    }

    /** 널 문자는 PostgreSQL 텍스트 컬럼에 저장할 수 없어 검증이 없으면 500이 난다. */
    @Test
    void 습관_내용의_제어_문자는_검증_단계에서_막고_기존_습관은_그대로다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");
        call(put("/api/pets/" + petId + "/traits"), token,
                "{\"traits\":[{\"category\":\"HABIT\",\"content\":\"코골이\"}]}")
                .andExpect(status().isOk());

        for (String bad : new String[] {"\\u0000", "줄\\n바꿈", "탭\\t", "끝\\n"}) {
            call(put("/api/pets/" + petId + "/traits"), token,
                    "{\"traits\":[{\"category\":\"HABIT\",\"content\":\"" + bad + "\"}]}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.message").value(startsWith("traits[0].content: ")));
        }
        assertThat(petTraitRepository.count()).isEqualTo(1);
    }

    @Test
    void 종_코드가_너무_길면_404가_아니라_검증_단계의_400이다() throws Exception {
        String token = tokenOf("a@test.com");

        call(post("/api/pets"), token, "{\"name\":\"뭉치\",\"speciesCode\":\"" + "D".repeat(21) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith("speciesCode: ")));
        assertThat(petRepository.count()).isZero();
    }

    /** 널 문자가 검색 조건 파라미터로 PostgreSQL에 가면 500이 될 수 있다. 제어 문자는 요청 단계에서 막는다. */
    @Test
    void 종_코드의_제어_문자는_검증_단계에서_막는다() throws Exception {
        String token = tokenOf("a@test.com");

        for (String bad : new String[] {"DOG\\u0000", "DO\\nG", "DOG\\t"}) {
            call(post("/api/pets"), token, "{\"name\":\"뭉치\",\"speciesCode\":\"" + bad + "\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.message").value(startsWith("speciesCode: ")));
        }
        assertThat(petRepository.count()).isZero();
    }

    // ---------- 습관·성격 ----------

    @Test
    void 습관_성격은_보낸_목록으로_통째로_바뀐다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");
        String url = "/api/pets/" + petId + "/traits";

        call(put(url), token, """
                {"traits":[
                  {"category":"PERSONALITY","content":"겁이 많지만 사람을 좋아한다"},
                  {"category":"FAVORITE","content":"고구마"}
                ]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traits.length()").value(2));

        call(put(url), token, """
                {"traits":[{"category":"HABIT","content":"산책 전에 꼭 한 바퀴 돈다"}]}""")
                .andExpect(status().isOk());

        call(get(url), token, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traits.length()").value(1))
                .andExpect(jsonPath("$.traits[0].category").value("HABIT"));
        assertThat(petTraitRepository.count()).isEqualTo(1);

        call(put(url), token, "{\"traits\":[]}").andExpect(status().isOk());
        assertThat(petTraitRepository.count()).isZero();
    }

    @Test
    void 습관_성격은_30개를_넘을_수_없다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");
        String items = IntStream.range(0, 31)
                .mapToObj(i -> "{\"category\":\"HABIT\",\"content\":\"습관" + i + "\"}")
                .collect(Collectors.joining(","));

        call(put("/api/pets/" + petId + "/traits"), token, "{\"traits\":[" + items + "]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    void 없는_분류면_400() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");

        call(put("/api/pets/" + petId + "/traits"), token, "{\"traits\":[{\"category\":\"CUTE\",\"content\":\"귀엽다\"}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    // ---------- 삭제 ----------

    @Test
    void 반려동물을_삭제하면_습관_성격도_함께_지워진다() throws Exception {
        String token = tokenOf("a@test.com");
        long petId = registerPet(token, "뭉치");
        call(put("/api/pets/" + petId + "/traits"), token, "{\"traits\":[{\"category\":\"HABIT\",\"content\":\"코골이\"}]}")
                .andExpect(status().isOk());

        call(delete("/api/pets/" + petId), token, null).andExpect(status().isNoContent());

        assertThat(petRepository.count()).isZero();
        assertThat(petTraitRepository.count()).isZero();
        call(get("/api/pets/" + petId), token, null).andExpect(status().isNotFound());
    }

    @Test
    void 탈퇴하면_내_반려동물과_기록이_모두_지워지고_남의_것은_남는다() throws Exception {
        String leaving = tokenOf("a@test.com");
        String staying = tokenOf("b@test.com");
        long myPet = registerPet(leaving, "뭉치");
        registerPet(staying, "남의개");
        call(put("/api/pets/" + myPet + "/traits"), leaving, "{\"traits\":[{\"category\":\"HABIT\",\"content\":\"코골이\"}]}")
                .andExpect(status().isOk());

        call(delete("/api/members/me"), leaving, null).andExpect(status().isNoContent());

        assertThat(memberRepository.count()).isEqualTo(1);
        assertThat(petRepository.count()).isEqualTo(1);
        assertThat(petTraitRepository.count()).isZero();
    }

    /** 탈퇴 리스너는 탈퇴 트랜잭션 안에서만 실행돼야 한다(롤백 공유). 트랜잭션 없이 부르면 아무것도 지우지 않고 실패한다. */
    @Test
    void 탈퇴_리스너는_트랜잭션_밖에서_부르면_실패한다() throws Exception {
        String token = tokenOf("a@test.com");
        registerPet(token, "뭉치");
        Long memberId = memberRepository.findAll().get(0).getId();

        assertThatThrownBy(() -> petService.onMemberDeleted(new MemberDeletedEvent(memberId)))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(petRepository.count()).isEqualTo(1);
    }
}
