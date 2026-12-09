# 11. 트랜잭션 경계: DTO는 어디서 만들고, 트랜잭션은 누가 요구하나

> 이 강의 한 줄 요약: **엔티티를 DTO로 바꾸는 일은 트랜잭션이 살아 있는 서비스 안에서 끝낸다. 그러면 컨트롤러는 "무엇을 미리 읽어 뒀는지" 몰라도 된다. 그리고 "반드시 바깥 트랜잭션 안에서 실행돼야 하는" 메서드는 주석이 아니라 전파 속성(`MANDATORY`)으로 그 전제를 강제한다.**

이 강의는 PR #8의 자동 리뷰(Gemini)가 지적한 두 가지를 반영하며 쓴 것이다. "Controller가 `@EntityGraph`에 암묵적으로 의존한다"(4-1)와 "탈퇴 리스너의 트랜잭션 전제가 코드로 강제되지 않는다"(2-2)다. 둘 다 버그는 아니었다. **지금은 맞게 동작하지만, 누군가 무심코 고치는 순간 깨지는 구조**에 대한 지적이었다.

## 1. 왜 필요한가

### 1차 구현의 모양

```java
// PetController.java (1차)
@GetMapping("/{petId}")
public PetResponse detail(@AuthenticationPrincipal Long memberId, @PathVariable Long petId) {
    return PetResponse.from(petService.getOwnedPet(memberId, petId));
    //     ^^^^^^^^^^^^^^^^ 서비스가 돌려준 엔티티를 컨트롤러에서 DTO로 바꾼다
}
```

`PetResponse.from`은 `pet.getSpecies().getCode()`를 부른다. `species`는 LAZY라(01강), 미리 읽어 두지 않았다면 이 순간 DB에 가야 한다. 그런데 `open-in-view=false`라서 컨트롤러에 도착했을 때는 트랜잭션도, DB 연결도 이미 닫혀 있다. 결과는 `LazyInitializationException`이다.

1차 구현은 이 문제를 `@EntityGraph`로 풀었다. 서비스가 부르는 조회에 "species도 같이 읽어라"를 붙여 둔 것이다. 동작은 한다. 하지만 이 코드가 맞게 돌려면 **세 파일이 서로의 사정을 알아야 한다.**

```text
PetController     : PetResponse.from(pet)을 부른다
PetResponse       : pet.getSpecies()를 읽는다            ← "species가 로딩돼 있어야 한다"는 주석
PetRepository     : @EntityGraph(attributePaths = "species")
```

2차에서 `GET /api/albums/{id}`처럼 반려동물을 꺼내는 새 경로가 생긴다고 하자. 새 조회 메서드에 `@EntityGraph`를 빠뜨리면 컴파일은 되고, 서비스 단위로는 문제가 없어 보인다. 응답을 만드는 순간 컨트롤러에서 터진다. 주석은 경고할 수 있지만, 컴파일러가 그 경고를 확인해 주지는 않는다.

### 비유: 포장은 창고 안에서

택배 창고(트랜잭션)에서 물건을 꺼내 고객에게 보내는 상황이다.

- **1차 방식**: 창고 직원이 물건을 **포장하지 않은 채** 문 밖의 배송 기사(컨트롤러)에게 넘긴다. 배송 기사가 길에서 포장한다. 그런데 부속품(species)이 창고 안에 있으면? 창고 문은 이미 잠겼다. 그래서 창고 직원이 "이 물건은 부속품까지 미리 꺼내 둬야 한다"는 목록(`@EntityGraph`)을 따로 들고 있어야 한다.
- **바꾼 방식**: 창고 직원이 **창고 안에서 포장까지 끝내고**(DTO 변환) 상자만 넘긴다. 부속품이 필요하면 포장하는 김에 선반에서 꺼내면 된다. 배송 기사는 상자 안을 몰라도 된다.

## 2. 동작 원리: 트랜잭션 안과 밖

```text
요청 ──► Controller ──► Service (@Transactional 시작) ──► Repository
                          │  엔티티 조회, 변경, 지연 로딩 가능
                          │  ◄── [바꾼 방식] 여기서 DTO로 변환
                        (@Transactional 끝: 커밋, 영속성 컨텍스트 닫힘)
         Controller ◄──── 반환
            │  ◄── [1차 방식] 여기서 DTO로 변환: 지연 로딩 불가
응답 ◄──────┘
```

트랜잭션이 살아 있는 동안에는 **영속성 컨텍스트(07강의 작업대)**도 살아 있다. 작업대 위의 엔티티는 LAZY 프록시를 건드리면 그 자리에서 DB에 가서 채워 온다. 트랜잭션이 끝나면 작업대가 치워지고, 엔티티는 "준영속" 상태가 된다. 이때 프록시를 건드리면 채워 올 방법이 없다.

`open-in-view=true`는 이 작업대를 **응답이 나갈 때까지** 치우지 않는 설정이다. 편하지만, 요청이 처리되는 내내 DB 연결을 쥐고 있어 트래픽이 몰리면 연결이 바닥난다. 2단계에서 이 설정을 끈 이유다.

## 3. 이 프로젝트의 코드 읽기

### 서비스가 DTO를 돌려준다

```java
// PetService.java
/**
 * Controller가 부르는 메서드는 트랜잭션 안에서 DTO로 바꿔 돌려준다.
 * 변환할 때 영속성 컨텍스트가 살아 있으므로, Controller는 "무엇을 미리 읽어 뒀는지" 알 필요가 없다.
 */
@Transactional
public PetResponse register(Long memberId, PetCreateRequest request) {
    ...
    return PetResponse.from(petRepository.save(pet));
}

public List<PetResponse> getMyPets(Long memberId) {
    return petRepository.findAllByMemberIdOrderByIdAsc(memberId).stream()
            .map(PetResponse::from)
            .toList();
}

public PetResponse getDetail(Long memberId, Long petId) {
    return PetResponse.from(getOwnedPet(memberId, petId));
}
```

```java
// PetController.java
@GetMapping("/{petId}")
public PetResponse detail(@AuthenticationPrincipal Long memberId, @PathVariable Long petId) {
    return petService.getDetail(memberId, petId);
}
```

1차 컨트롤러도 엔티티를 import하지는 않았다. `PetResponse.from(petService.getOwnedPet(...))`처럼 타입 이름을 쓰지 않고 바로 넘겼기 때문이다. 그래서 import 목록만 봐서는 차이가 보이지 않는다. 달라진 것은 **엔티티가 컨트롤러까지 흘러오느냐**다. 지금은 서비스가 돌려주는 값이 처음부터 DTO라서, 컨트롤러에서 엔티티를 건드릴 방법 자체가 없다. 컨트롤러는 HTTP(주소, 상태 코드, 인증 정보)만 알고, 엔티티는 서비스 아래에만 있다. `PetTraitService`도 같은 방식으로 `PetTraitsResponse`를 돌려준다.

### 엔티티를 돌려주는 메서드도 남아 있다

```java
// PetService.java
public Pet getOwnedPet(Long memberId, Long petId) { ... }               // species 포함, 잠그지 않음 (상세 조회)
public Pet getOwnedPetForUpdate(Long memberId, Long petId) { ... }      // 잠금 (수정, 삭제, 습관 교체)
public void verifyOwnership(Long memberId, Long petId) { ... }          // 존재 확인만
```

이 메서드들은 컨트롤러가 아니라 **같은 서비스 안이나 다른 서비스**(`PetTraitService`, 2차의 사진 서비스)가 부른다. 부르는 쪽도 `@Transactional` 안에 있으므로, 돌려받은 엔티티는 여전히 작업대 위에 있다. 엔티티를 받아야 `new PetTrait(pet, ...)`처럼 연관관계를 맺을 수 있다.

정리하면 규칙은 이렇다.

| 누가 부르나 | 무엇을 돌려주나 | 이유 |
| --- | --- | --- |
| 컨트롤러 | DTO | 트랜잭션 밖으로 나가는 값이다 |
| 같은 트랜잭션 안의 다른 서비스 | 엔티티 | 연관관계를 맺거나 값을 바꿔야 한다 |

### 종 조회도 같은 규칙으로 (2차 리뷰 반영)

처음 정리할 때 `SpeciesService.getAll()`만 엔티티(`List<Species>`)를 반환하고 컨트롤러가 `SpeciesResponse::from`으로 바꾸고 있었다. `Species`에는 지연 로딩할 연관이 없어서 버그는 아니었다. 하지만 "컨트롤러가 부르는 서비스 메서드는 DTO를 돌려준다"는 규칙에 **예외가 하나** 생기면, 다음 사람이 어느 쪽이 따를 모양인지 헷갈린다. 지금은 `getAll()`도 `List<SpeciesResponse>`를 돌려준다. 규칙은 "버그가 날 때만" 적용하는 것이 아니라 예외 없이 적용해야 읽는 사람이 믿을 수 있다.

### 수정은 종을 한 번 더 읽는다

수정(`update`)은 잠금 조회(`getOwnedPetForUpdate`)로 반려동물을 읽는다. 이 조회는 species를 조인하지 않는다(09강). 그래서 응답을 만들 때 `pet.getSpecies()`가 처음 불리는 순간 종을 단건 SELECT로 읽어 온다. 서비스 메서드가 아직 트랜잭션 안이라서 가능한 일이다. 컨트롤러에서 변환했다면 `LazyInitializationException`이 났을 것이다. 이 변경이 안전한 것이 이 강의의 선택 덕분이다.

### 대가: 실수가 "실패"에서 "느림"으로 바뀌었다

이 변경에는 대가가 있다. 실제로 확인한 결과다. 목록 조회의 `@EntityGraph`를 지우고 테스트를 돌렸다.

```text
[1차 방식] select ... from pet ... where member_id=?
           → LazyInitializationException (테스트 실패)

[바꾼 방식] select ... from pet ... where member_id=?
           select ... from species s1_0 where s1_0.id=?    ← 지연 로딩이 트랜잭션 안에서 성공
           → 응답 정상 (테스트 통과)
```

1차 방식에서는 `@EntityGraph`를 빠뜨리면 **바로 터졌다.** 터지니까 곧바로 발견된다. 바꾼 방식에서는 **조용히 쿼리가 늘어난다**(01강의 N+1). 반려동물 세 마리일 때는 아무도 모른다. 2차의 사진 목록(수백 장)에서 같은 실수를 하면, 운영에서 "느려졌다"로 처음 드러난다.

| | 1차 방식 (컨트롤러에서 변환) | 바꾼 방식 (서비스에서 변환) |
| --- | --- | --- |
| `@EntityGraph` 빠뜨리면 | 예외, 테스트 실패 | 동작함, 쿼리 증가 |
| 발견 시점 | 개발 중 | 성능 문제로 나중에 |
| 컨트롤러가 알아야 할 것 | 어떤 연관이 로딩돼 있는지 | 없음 |
| `@EntityGraph`의 의미 | 동작의 조건 | 성능 최적화 |

그런데도 바꾼 이유는 이렇다. **"응답이 깨지는 버그"가 "쿼리가 많아지는 비효율"보다 훨씬 나쁘다.** 그리고 쿼리 수는 따로 지킬 수 있다. `spring.jpa.show-sql`로 눈으로 확인하는 것부터, 테스트에서 실행된 쿼리 수를 세어 단언하는 방법(Hibernate 통계 `hibernate.generate_statistics`, datasource-proxy 같은 도구)까지 있다. 지금은 쿼리 수 테스트를 두지 않았다. 2차의 사진 목록처럼 개수가 많은 조회가 생길 때 도입을 검토한다.

## 4. 전파 속성: 트랜잭션을 "요구"하기

### 전파(propagation)란

`@Transactional` 메서드가 불릴 때, **이미 진행 중인 트랜잭션이 있으면 어떻게 할지**를 정하는 규칙이다.

| 전파 속성 | 바깥 트랜잭션이 있으면 | 없으면 | 쓰는 때 |
| --- | --- | --- | --- |
| `REQUIRED` (기본) | 참여 | 새로 시작 | 대부분 |
| `REQUIRES_NEW` | 바깥을 잠시 멈추고 새로 시작 | 새로 시작 | 바깥이 롤백돼도 남아야 하는 기록(감사 로그) |
| `NESTED` | 저장점(savepoint)을 만들고 참여 | 새로 시작 | 일부만 되돌리고 싶을 때 |
| `SUPPORTS` | 참여 | 트랜잭션 없이 실행 | 있어도 없어도 되는 읽기 |
| `NOT_SUPPORTED` | 바깥을 잠시 멈추고 트랜잭션 없이 | 트랜잭션 없이 | 오래 걸리는 외부 호출 |
| **`MANDATORY`** | 참여 | **예외** (`IllegalTransactionStateException`) | 반드시 누군가의 트랜잭션 안에서만 의미가 있을 때 |
| `NEVER` | **예외** | 트랜잭션 없이 | 트랜잭션 안에서 부르면 안 될 때 |

### REQUIRED의 함정: 조용히 혼자 시작한다

탈퇴 리스너의 1차 구현은 기본값 `REQUIRED`였다.

```java
@EventListener
@Transactional                    // = propagation = REQUIRED
public void onMemberDeleted(MemberDeletedEvent event) { ... }
```

주석에는 "MemberService.delete와 같은 트랜잭션에서 동기로 실행된다. 여기서 예외가 나면 탈퇴 전체가 롤백된다"고 적혀 있었다. 지금은 사실이다. `MemberService.delete`가 `@Transactional` 안에서 이벤트를 발행하기 때문이다.

그런데 언젠가 누군가가 이렇게 바꾼다고 해 보자.

- 리스너에 `@Async`를 붙인다(05강의 함정 2). 리스너가 다른 스레드에서 돈다.
- 다른 곳에서 트랜잭션 없이 이벤트를 발행한다.

`REQUIRED`는 바깥 트랜잭션이 없으면 **새 트랜잭션을 혼자 시작한다.** 리스너는 반려동물을 지우고 자기 트랜잭션을 커밋한다. 그 뒤 회원 삭제가 실패해 롤백되면? 회원은 남았는데 반려동물은 사라졌다. 아무 예외도, 경고도 없다. 주석에 적힌 전제가 깨졌는데 코드는 모른다.

### MANDATORY: 전제를 코드로

```java
// PetService.java
/**
 * MANDATORY: 진행 중인 트랜잭션이 없으면 실행하지 않고 예외를 던진다.
 * 누군가 발행 쪽 트랜잭션을 없애거나 @Async를 붙이면 조용히 따로 커밋되는 대신 바로 실패한다.
 */
@EventListener
@Transactional(propagation = Propagation.MANDATORY)
public void onMemberDeleted(MemberDeletedEvent event) { ... }
```

비유하면 `REQUIRED`는 "보호자가 없으면 혼자 들어가도 됩니다"이고, `MANDATORY`는 "보호자 동반 필수"다. 혼자 온 아이는 입구에서 돌려보낸다. 문제가 생기는 자리(입구)에서 바로 드러나게 하는 것이다.

같은 이유로 잠금 조회에도 붙였다(09강).

```java
@Transactional(propagation = Propagation.MANDATORY)
public Pet getOwnedPetForUpdate(Long memberId, Long petId) { ... }
```

잠금은 트랜잭션이 끝날 때 풀린다. 트랜잭션 없이 부르면 잠금을 얻자마자 놓친다. "부르는 쪽 트랜잭션 안에서만 의미가 있다"는 점이 탈퇴 리스너와 같다.

### 테스트

```java
// PetApiTest.java
/** 탈퇴 리스너는 탈퇴 트랜잭션 안에서만 실행돼야 한다(롤백 공유). 트랜잭션 없이 부르면 아무것도 지우지 않고 실패한다. */
@Test
void 탈퇴_리스너는_트랜잭션_밖에서_부르면_실패한다() {
    ...
    assertThatThrownBy(() -> petService.onMemberDeleted(new MemberDeletedEvent(memberId)))
            .isInstanceOf(IllegalTransactionStateException.class);
    assertThat(petRepository.count()).isEqualTo(1);    // 아무것도 지워지지 않았다
}
```

테스트 메서드에는 트랜잭션이 없으므로, 리스너를 직접 부르면 "보호자 없이 온 아이"가 된다. 정상 경로(탈퇴 API를 통한 삭제)는 기존 테스트 `탈퇴하면_내_반려동물과_기록이_모두_지워지고_남의_것은_남는다`가 그대로 확인한다.

## 5. 흔한 함정

1. **같은 클래스 안에서 부르면 어노테이션이 무시된다.** 스프링의 `@Transactional`은 **프록시**가 메서드 호출을 가로채서 동작한다. 같은 객체 안에서 `this.getOwnedPetForUpdate(...)`를 부르면 프록시를 거치지 않는다. 실제로 `PetService.delete`가 같은 클래스의 `getOwnedPetForUpdate`를 부를 때는 `MANDATORY` 검사가 일어나지 않는다. `delete` 자체가 `@Transactional`이라 문제는 없지만, "붙여 놨으니 항상 검사된다"고 믿으면 안 된다. 다른 빈(`PetTraitService`)에서 부를 때만 검사된다.
2. **`readOnly` 트랜잭션 안에서 변환하면서 값을 바꾸기.** `getMyPets`, `getDetail`은 클래스의 `readOnly = true`를 따른다. 변환 중에 실수로 엔티티 값을 바꿔도 flush되지 않는다(07강). DTO 변환 메서드(`from`)는 엔티티를 **읽기만** 해야 한다.
3. **DTO 안에 엔티티를 넣기.** `record PetResponse(Pet pet)`처럼 엔티티를 그대로 담으면 서비스에서 변환한 의미가 사라진다. 컨트롤러로 나간 엔티티는 다시 지연 로딩 문제를 일으킨다. DTO에는 값(문자열, 숫자, 날짜, enum)만 담는다.
4. **모든 메서드에 `MANDATORY`를 붙이기.** 컨트롤러가 직접 부르는 메서드에 붙이면 컨트롤러에는 트랜잭션이 없으므로 항상 실패한다. `MANDATORY`는 "남의 트랜잭션에 얹혀야만 의미가 있는" 메서드에만 쓴다.
5. **변환이 무거워지기.** DTO 변환에서 연관을 따라가며 지연 로딩을 하면, 그 쿼리도 모두 트랜잭션 안에서 실행된다. 3절의 대가처럼 쿼리 수를 눈여겨본다.

## 6. 대안과 비교

| 방법 | 장점 | 단점 |
| --- | --- | --- |
| 컨트롤러에서 변환 + `@EntityGraph` (1차) | 서비스가 엔티티를 돌려줘 재사용하기 쉽다. 빠뜨리면 즉시 실패해 발견이 빠르다 | 컨트롤러·DTO·리포지토리가 서로의 사정을 알아야 한다 |
| **서비스에서 변환 (선택)** | 컨트롤러가 엔티티를 모른다. 지연 로딩 예외가 구조적으로 사라진다 | `@EntityGraph`를 빠뜨리면 N+1이 조용히 생긴다. 서비스 메서드가 화면(응답 모양)에 묶인다 |
| `open-in-view=true` | 코드 변경이 없다 | 요청 내내 DB 연결을 쥔다. 지연 로딩 버그와 N+1이 모두 숨는다 |
| DTO 직접 조회 (`select new ...PetResponse(...)`) | 필요한 열만 읽어 가장 빠르다. 지연 로딩 자체가 없다 | 조회용 쿼리가 화면마다 늘어난다. 엔티티의 규칙(메서드)을 쓸 수 없다 |
| 읽기/쓰기 모델 분리 (CQRS) | 조회와 변경을 각자 최적화한다 | 지금 규모에는 구조가 과하다 |
| ArchUnit으로 "컨트롤러는 엔티티를 import하지 않는다" 검사 | 규칙을 테스트로 강제한다 | 라이브러리가 하나 늘어난다. 모듈이 늘어나면 검토할 만하다 |

## 직접 해 보기

1. `PetRepository.findAllByMemberIdOrderByIdAsc`의 `@EntityGraph`를 지우고, `spring.jpa.show-sql=true`로 `PetApiTest.내_목록에는_내_반려동물만_나온다`를 돌려 보자. 테스트는 통과하는가? 종을 읽는 SELECT가 몇 번 찍히는가? 반려동물을 세 마리 등록하면 몇 번이 될까(종이 모두 DOG라는 점과 1차 캐시를 생각해 보자)? 되돌리자.
2. `PetService.onMemberDeleted`의 전파를 기본값(`@Transactional`)으로 바꾸고 `PetApiTest`를 돌려 보자. `탈퇴_리스너는_트랜잭션_밖에서_부르면_실패한다`가 실패한다. 실패 메시지에서 "반려동물이 몇 마리 남았는가"를 확인하고, 그것이 운영에서 어떤 상황에 해당하는지 설명해 보자. 되돌리자.
3. 1차 구현(`git show f287a82:src/main/java/org/example/pawgeun/pet/controller/PetController.java`)과 지금의 `PetController`를 비교해 보자. 둘 다 엔티티를 import하지 않는다. 그런데 1차에서는 엔티티가 컨트롤러를 지나갔다. 어느 줄에서 지나갔는가? import 검사(ArchUnit 같은 도구)만으로 이런 흐름을 막을 수 있을까?
4. 생각해 보기: 2차에서 "앨범 상세"가 반려동물 정보, 사진 20장, 각 사진의 촬영 날짜를 함께 보여 준다면, 서비스에서 DTO를 만들 때 어떤 조회를 미리 준비해야 쿼리가 폭발하지 않을까?
