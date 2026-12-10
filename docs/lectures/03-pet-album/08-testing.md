# 08. 테스트: 엔티티 단위 테스트, 테스트 격리, 운영과 같은 설정

> 이 강의 한 줄 요약: **규칙은 엔티티 단위 테스트로 빠르고 촘촘하게, 흐름은 통합 테스트로 굵게 확인한다. 그리고 테스트 환경이 운영과 다르면, 테스트가 통과해도 아무것도 보장하지 않는다.**

## 1. 이번 단계의 테스트 구성

| 파일 | 종류 | 스프링 | DB | 개수 | 확인하는 것 |
| --- | --- | --- | --- | --- | --- |
| `DomainPreconditionsTest` | 단위 | 안 띄움 | 없음 | 5 | 공통 값 규칙(공백·길이·null)을 단독으로 (10강) |
| `PetTest` | 단위 | 안 띄움 | 없음 | 16 | 날짜 규칙, 상태 전환, 부분 수정, 빈 이름·내용 거부, 길이 경계값, 연관관계 null 검사, 종 코드 정규화 |
| `PetApiTest` | 통합 | 띄움 | H2 | 22 | 인증·소유권·검증·저장·삭제 흐름 전체, 탈퇴 리스너의 트랜잭션 전제, 전각 공백이 검증 단계에서 막히는지, 종 코드의 대소문자·공백 |
| `PetTraitServiceTest` | 통합 | 띄움 | H2 | 2 | HTTP 없이 서비스를 직접 불러, DTO를 거치지 않는 경로의 개수 제한 확인 |
| `PetTraitConcurrencyTest` | 통합(동시성) | 띄움 | H2 | 1 | 같은 반려동물의 습관 교체가 차례로 실행되는지 (09강) |
| `PetUpdateConcurrencyTest` | 통합(동시성) | 띄움 | H2 | 2 | 수정이 삭제·다른 수정과 겹칠 때 (09강) |
| `MemberWithdrawalConcurrencyTest` | 통합(동시성) | 띄움 | H2 | 4 | 탈퇴가 등록·반려동물 삭제와 겹칠 때(데드락 없음), 락 타임아웃의 409 (15강) |

**PostgreSQL에서도 돌려 봤다.** 테스트 DB는 H2지만, 운영 DB는 PostgreSQL이다. 임시 PostgreSQL 17 컨테이너를 띄워 `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` 환경 변수를 주고 전체 테스트를 돌렸고, 동시성 테스트를 포함해 모두 통과했다(2회차 62개, 3회차 71개, 4회차 79개, 5회차 80개, 7회차 83개, 8회차 86개). 환경 변수만 바꾼 재실행은 Gradle이 "입력이 같다"며 건너뛰므로 `./gradlew test --rerun-tasks`가 필요하다. H2에서는 보이지 않는 차이가 있다(14강: `delete`의 `@Transactional`을 지우면 PostgreSQL에서만 실패하는 테스트가 하나 더 있다). 그래서 중요한 동시성·트랜잭션 변경 뒤에는 운영과 같은 DB로 한 번 돌려 보는 것이 좋다. 이 방식은 CI에 넣지 않았다. 필요해지면 Testcontainers 도입을 검토한다.

PR 리뷰를 반영하면서 테스트를 늘렸다(1차 27개 → 리뷰 반영 후 43개). 동시성 테스트는 "스레드 두 개의 순서를 어떻게 강제하나"라는 별도 기술이 필요해서 09강에서 따로 다룬다. 서비스를 직접 부르는 `PetTraitServiceTest`는 "HTTP 말고 다른 곳에서 이 서비스를 부르면?"이라는 질문에 답한다. 요청 DTO의 `@Size`는 컨트롤러를 거칠 때만 실행되므로, 엔티티와 서비스의 방어선은 이 경로로만 확인할 수 있다.

2단계 08강의 "부품 검사 vs 시운전" 구분이 그대로 이어진다. 날짜 조합은 경우의 수가 많다. 이것을 전부 HTTP 요청으로 확인하면 느리고, 실패했을 때 원인이 어디인지(필터? 검증? 엔티티?) 찾기 어렵다. 그래서 **규칙은 엔티티에서**, **연결은 API에서** 확인한다.

## 2. 엔티티 단위 테스트: PetTest

```java
class PetTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);
    private static final Species DOG = new Species("DOG", "강아지");

    private Pet pet(LocalDate birth, LocalDate adopted, LocalDate passed) {
        return new Pet(null, DOG, " 뭉치 ", "", birth, adopted, passed, TODAY);
    }

    @Test
    void 수정_후의_날짜_조합도_검증한다() {
        Pet pet = pet(null, LocalDate.of(2020, 5, 1), null);

        // 생일만 보냈지만, 기존 입양일보다 늦으므로 거부해야 한다.
        assertThatThrownBy(() -> pet.update(null, null, LocalDate.of(2021, 1, 1), null, null, false, TODAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("adoptedDate");
    }
}
```

### 비유: 교과서 예제 문제

엔티티 테스트는 **교과서 예제 문제**다. 실험 장비(스프링, DB) 없이 종이와 연필(new와 메서드 호출)만으로 규칙을 확인한다. 한 문제에 1밀리초도 안 걸린다.

### 엔티티를 테스트하기 쉽게 만든 설계

- **"오늘"을 인자로 받는다(06강).** 시계를 고정할 필요도 없이 `TODAY` 상수 하나로 끝난다.
- **회원 자리에 `null`을 넣을 수 있다.** 날짜 규칙은 회원과 무관하다. DB에 저장하지 않으니 `NOT NULL` 제약도 상관없다. "이 테스트에 필요한 것만 준비한다"는 원칙이다.
- **엔티티가 규칙을 스스로 지킨다.** 서비스에 규칙이 흩어져 있었다면 서비스를 띄우기 위해 Repository 가짜 객체(mock)를 만들어야 했을 것이다.

### 경계값을 꼭 넣는다

```java
@Test void 미래_날짜는_거부한다()  { pet(TODAY.plusDays(1), ...) → 예외 }
@Test void 오늘은_허용한다()       { pet(TODAY, TODAY, TODAY)  → 정상 }
```

버그는 경계에 산다. `isAfter`를 실수로 `!isBefore`로 쓰면 "오늘"이 거부된다. 미래만 테스트해서는 이 실수를 못 잡는다. **바로 안쪽과 바로 바깥쪽**을 함께 확인한다.

## 3. 통합 테스트: PetApiTest

### 도우미 메서드로 소음 줄이기

```java
private String tokenOf(String email) { ... 가입 → 로그인 → 토큰 }

private ResultActions call(MockHttpServletRequestBuilder request, String token, String json) {
    request.header("Authorization", "Bearer " + token);
    if (json != null) request.contentType(MediaType.APPLICATION_JSON).content(json);
    return mockMvc.perform(request);
}

private long registerPet(String token, String name) { ... }
```

모든 요청에 토큰 헤더와 Content-Type을 붙이는 코드가 반복되면, 테스트에서 **정작 중요한 부분**(무엇을 보내고 무엇을 기대하는가)이 묻힌다. 도우미로 빼면 테스트 본문이 "시나리오"처럼 읽힌다.

```java
call(get("/api/pets/" + petId), stranger, null)
        .andExpect(status().isNotFound());
```

### 부정 테스트가 핵심이다

API 테스트 중 성공 경로는 일부뿐이고, 대부분은 **막혀야 할 것이 막히는가**를 본다.

- 토큰 없이 → 401
- 남의 반려동물 → 404 (조회, 수정, 삭제, 습관 모두)
- 없는 종 → 400 `SPECIES_NOT_FOUND`
- 미래 날짜, 모순된 PATCH, 공백 이름, 31개 습관, 없는 분류, 숫자가 아닌 id → 400

보안 기능(소유권)은 "되는 것"보다 "안 되는 것"이 중요하다. 그리고 막혔을 때 **아무것도 바뀌지 않았는지**까지 확인한다.

```java
@Test
void 검증에_실패한_수정은_DB에_반영되지_않는다() {
    call(patch(...), token, "{\"name\":\"몽이\",\"passedDate\":\"2014-01-01\"}")
            .andExpect(status().isBadRequest());
    call(get(...), token, null)
            .andExpect(jsonPath("$.name").value("뭉치"));    // 롤백 확인
}
```

## 4. 테스트 격리: 실험실 청소

### 문제

스프링 테스트는 **애플리케이션 컨텍스트를 캐시해서 재사용**한다. `AuthApiTest`와 `PetApiTest`가 같은 설정이면 같은 컨텍스트, 즉 **같은 H2 DB**를 쓴다. 앞 테스트가 남긴 데이터가 다음 테스트에 보인다.

3단계에서 문제가 하나 더 생겼다. `AuthApiTest`는 매 테스트 전에 `memberRepository.deleteAll()`을 한다. 그런데 `PetApiTest`가 반려동물을 남겨 두면, 그 반려동물이 회원을 외래키로 참조하고 있어서 **회원을 지울 수 없다.** 다른 클래스의 테스트가 엉뚱하게 실패한다. 실행 순서에 따라 결과가 달라지는 최악의 종류다.

### 비유

실험실을 여러 조가 번갈아 쓴다. 앞 조가 시약을 그대로 두고 가면, 다음 조의 실험이 오염된다. 그래서 **쓰기 전에도, 쓰고 나서도** 치운다.

### 코드

```java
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
```

- **앞뒤로 모두 정리한다.** `@BeforeEach`는 내 테스트를 깨끗하게, `@AfterEach`는 다음 클래스를 깨끗하게 만든다.
- **자식부터 지운다(07강).**
- **`deleteAllInBatch`**: `deleteAll()`은 전부 SELECT한 뒤 하나씩 지운다. `deleteAllInBatch()`는 `DELETE FROM 테이블` 한 번이다. 테스트가 빨라진다.
- **종은 지우지 않는다(04강).** 서버 기동 때 한 번만 들어가는 기준 데이터다.

### 다른 방법: @Transactional 테스트

테스트 메서드에 `@Transactional`을 붙이면 테스트가 끝날 때 자동으로 롤백된다. 청소 코드가 필요 없다. 그런데 이 프로젝트는 쓰지 않았다.

- 테스트의 트랜잭션이 서비스 트랜잭션까지 감싸 버려서, **운영과 다르게 동작한다.** 예를 들어 서비스가 끝나도 커밋되지 않으므로 "커밋 때 나가는 SQL"(07강)의 오류를 못 잡고, 트랜잭션이 끝난 뒤의 지연 로딩 오류(01강)도 못 잡는다.
- MockMvc 요청이 같은 스레드에서 돌아서 롤백은 되지만, "실제 요청처럼" 테스트한다는 통합 테스트의 목적이 흐려진다.

## 5. 운영과 같은 설정: 이번 단계에서 찾은 진짜 버그

01강의 실험(`@EntityGraph` 지우기)을 하다가 이상한 점을 발견했다. **`@EntityGraph`를 지워도 테스트가 통과했다.** 운영이라면 `LazyInitializationException`이 나야 하는 코드였다.

원인은 테스트 설정 파일이었다.

```text
src/main/resources/application.properties    ← spring.jpa.open-in-view=false
src/test/resources/application.properties    ← 이 줄이 없었다
```

같은 이름의 파일이 클래스패스에 둘 있으면 테스트에서는 **테스트 쪽 파일만 읽힌다.** main 파일에 테스트 파일이 "덧붙는" 것이 아니라, 테스트 파일이 main 파일을 **대신한다.** 그래서 테스트에서는 `open-in-view`가 기본값 `true`였다. 트랜잭션이 끝난 뒤에도 DB 연결이 살아 있어서, 컨트롤러의 지연 로딩이 조용히 성공하고 있었다. 테스트 로그에는 경고가 찍혀 있었다.

```text
WARN ... spring.jpa.open-in-view is enabled by default. ...
```

### 비유

시운전을 실내 주행장에서 했는데, 주행장 바닥이 실제 도로와 달리 **미끄럼 방지 처리가 되어 있었다.** 실내에서는 브레이크가 잘 들었지만, 실제 빗길에서는 미끄러진다. 시험 환경이 실제와 다르면 시험 통과는 아무것도 보장하지 않는다.

### 고친 내용

```properties
# src/test/resources/application.properties
# 주의: 이 파일은 main의 application.properties를 "덮어쓰는" 게 아니라 "대신한다".
# 같은 이름의 파일이 클래스패스에 둘이면 테스트 쪽만 읽힌다. main의 설정 중 테스트에도 필요한 것은 여기에 다시 적는다.
...
# 운영과 같게 끈다. 켜져 있으면 트랜잭션 밖 지연 로딩이 테스트에서만 성공해 버그를 숨긴다.
spring.jpa.open-in-view=false
```

고친 뒤 `@EntityGraph`를 지우면 테스트가 `LazyInitializationException`으로 **실패했다.** 테스트가 이 실수를 잡게 된 것이다.

> **리뷰 반영 후의 변화.** 이 실험은 1차 구현 기준이다. 리뷰 반영(11강)으로 DTO 변환이 서비스의 트랜잭션 안으로 들어갔다. 그래서 지금은 `@EntityGraph`를 지워도 지연 로딩이 트랜잭션 안에서 **성공하고 테스트도 통과한다.** 대신 종을 읽는 SELECT가 따로 나간다(N+1, 직접 확인했다). 설정 버그를 고친 의미는 그대로다. 테스트가 운영과 같은 조건에서 돈다. 달라진 것은 `@EntityGraph`를 빠뜨렸을 때의 결과다. 예전에는 동작이 **실패**했고, 지금은 쿼리가 **늘어난다.** 이 트레이드오프는 11강에서 다룬다.

### 교훈

- 테스트 로그의 **WARN을 무시하지 않는다.**
- 테스트 전용 설정은 "운영과 달라야 하는 것"(DB 주소, 비밀값)만 바꾸고, 나머지는 운영과 같게 둔다.
- 더 근본적인 방법은 테스트 파일 이름을 `application-test.properties`로 바꾸고 `@ActiveProfiles("test")`로 켜는 것이다. 프로필 파일은 main 파일을 **대신하지 않고 덧붙는다.** 그러면 같은 설정을 두 번 적을 필요가 없다. 테스트 클래스가 늘어나는 2차 이후에 검토한다.
- **"테스트가 실패해야 하는데 통과한다"를 확인하는 습관**이 이 버그를 찾았다. 코드를 일부러 망가뜨렸을 때 테스트가 실패하지 않는다면, 그 테스트는 그 부분을 지켜 주지 않는다는 뜻이다(이런 확인을 체계화한 것이 뮤테이션 테스트다).

## 6. 흔한 함정

1. **테스트끼리 데이터를 공유하기.** 실행 순서에 따라 결과가 바뀐다. 각 테스트는 자기가 쓸 데이터를 직접 만든다(`tokenOf`, `registerPet`).
2. **성공 경로만 테스트하기.** 보안·검증 기능은 실패 경로가 본체다.
3. **응답만 보기.** 404가 나왔어도 데이터가 바뀌었을 수 있다. 반대로 200과 바뀐 값이 응답에 보여도 DB에는 저장되지 않았을 수 있다. PATCH 응답은 메모리의 엔티티로 만들기 때문이다. 실제로 `PetService.update`의 `@Transactional`을 지워도 처음 작성한 테스트는 통과했다. 그래서 수정 후 GET으로 **다시 조회하는** 확인을 추가했고, 이제는 그 실수를 잡는다(07강).
4. **`LocalDate.now()`로 테스트 날짜 만들기.** 시간대가 다르면 깨진다(06강). `ClockConfig.ZONE` 기준으로 만든다.
5. **설정이 운영과 다른지 모르고 지나가기.** 이번 단계의 실제 사례다.

## 직접 해 보기

1. `PetApiTest`의 `@AfterEach`를 지우고 전체 테스트(`./gradlew test`)를 여러 번 돌려 보자. 항상 통과하는가? 실패한다면 어느 클래스의 어떤 테스트인가? 되돌리자.
2. `Pet.requireNotFuture`의 `date.isAfter(today)`를 `!date.isBefore(today)`로 바꾸고 `PetTest`를 돌려 보자. 어떤 테스트가 이 실수를 잡는가?
3. 테스트 설정의 `spring.jpa.open-in-view=false`를 지우고, 테스트 로그에서 `open-in-view` 경고를 찾아보자. 그다음 01강의 실험 2를 다시 해 보자.
4. 생각해 보기: `application-test.properties` + `@ActiveProfiles("test")`로 바꾸면, 2단계의 `JWT_SECRET` 환경변수 설정(`pawgeun.jwt.secret=${JWT_SECRET}`)은 테스트에서 어떻게 처리해야 할까?
