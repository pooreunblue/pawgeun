# 09. 경쟁 조건과 비관적 락: 화이트보드를 지우고 다시 쓰는 두 사람

> 이 강의 한 줄 요약: **"지우고 다시 쓰기"는 혼자 할 때만 안전하다. 두 요청이 겹치면 서로 상대가 쓰는 중인 내용을 보지 못해 둘 다 남는다. 같은 대상을 고치는 요청이 차례로 실행되도록, 부모 행에 잠금(`SELECT ... FOR UPDATE`)을 걸어 줄을 세운다.**

이 강의는 PR #8의 자동 리뷰(Gemini)가 찾아낸 문제를 고치면서 쓴 것이다. 1차 구현의 테스트 46개는 모두 통과하고 있었다. 테스트가 한 번에 요청 하나씩만 보내기 때문이다.

## 1. 왜 필요한가

습관·성격 전체 교체(`PUT /api/pets/{petId}/traits`)는 이렇게 동작한다(07강).

```text
1. DELETE FROM pet_trait WHERE pet_id = ?     (기존 목록 전부 삭제)
2. INSERT INTO pet_trait ...  × 새 목록 개수
3. 커밋
```

요청이 하나뿐이면 아무 문제가 없다. 그런데 같은 반려동물에 대해 이 요청이 **거의 동시에 두 번** 오면 어떻게 될까? 생각보다 흔하다.

- 사용자가 저장 버튼을 두 번 누른다.
- 모바일 네트워크가 느려 앱이 자동으로 재시도한다.
- 10단계의 가족 공유가 생기면, 두 사람이 같은 반려동물의 습관을 동시에 고친다.

### 비유: 화이트보드

회의실 화이트보드에 "뭉치의 습관"이 적혀 있다. A와 B가 각자 새 목록을 들고 와서 "다 지우고 내 목록으로 다시 쓰자"고 한다.

- A가 보드를 지우고 자기 목록 5줄을 쓰기 시작한다. 그런데 A는 **불투명한 가림막** 뒤에서 쓴다. 다 쓰고 가림막을 치우기(커밋) 전까지 다른 사람에게는 보이지 않는다.
- B가 들어와 보드를 본다. 가림막 뒤의 A의 글씨는 보이지 않는다. 지울 것이 없다고 생각하고 자기 목록 5줄을 쓴다.
- 둘 다 가림막을 치운다. 보드에는 **10줄**이 남는다.

해결책은 회의실에 **열쇠**를 하나 두는 것이다. 보드를 고치려는 사람은 먼저 열쇠를 가져가야 하고, 다 고치고 나서야 돌려놓는다. 열쇠가 없으면 문 앞에서 기다린다. 이 열쇠가 비관적 락이다.

## 2. 동작 원리: 왜 B는 A의 행을 지우지 못하나

### 트랜잭션 격리 수준 READ COMMITTED

PostgreSQL의 기본 격리 수준은 **READ COMMITTED**다. 이름 그대로 "커밋된 것만 읽는다"는 뜻이다. 다른 트랜잭션이 아직 커밋하지 않은 INSERT는 보이지 않는다. 비유의 "가림막"이 이것이다.

이 규칙 덕분에 다른 사람이 쓰다 만(롤백될 수도 있는) 데이터를 읽지 않는다(dirty read 방지). 하지만 대가가 있다. 아래 시간표를 보자. 습관이 0개인 반려동물에 두 요청이 겹친 경우다.

| 시각 | 요청 A의 트랜잭션 | 요청 B의 트랜잭션 | DB에 커밋된 습관 |
| --- | --- | --- | --- |
| t1 | `DELETE ... WHERE pet_id = 1` → 0행 | | 0 |
| t2 | `INSERT` × 5 (커밋 전) | | 0 |
| t3 | | `DELETE ... WHERE pet_id = 1` → **0행** (A의 5행은 안 보임) | 0 |
| t4 | 커밋 | | 5 |
| t5 | | `INSERT` × 5 | 5 |
| t6 | | 커밋 | **10** |

B의 DELETE는 잘못한 것이 없다. 그 순간 커밋된 습관은 정말로 0개였다. 각 트랜잭션은 자기 규칙대로 옳게 동작했는데, **둘을 합친 결과가 틀렸다.** 이런 상황을 **경쟁 조건(race condition)**이라고 부른다. 실행 순서(누가 언제 끼어드는지)에 따라 결과가 달라진다.

### 기존 습관이 있었다면?

습관이 이미 3개 있었다면 조금 다르게 흘러간다. A가 t1에서 기존 3행을 지우면, 그 3행에는 A의 **행 잠금**이 걸린다. B의 DELETE는 같은 3행을 지우려다 A가 끝날 때까지 기다린다. A가 커밋하면 B는 "그 3행은 이미 지워졌다"를 확인하고 넘어간다. 하지만 A가 새로 넣은 5행은 B의 DELETE가 시작될 때 없던 행이라 **여전히 지우지 않는다.** 결과는 똑같이 10개다.

즉 "DELETE가 어차피 잠금을 거니 괜찮겠지"는 틀렸다. DELETE는 **이미 있는 행**만 잠근다. 아직 없는 행(새로 들어올 행)은 잠글 수 없다.

### 30개 제한도 뚫린다

요청 DTO는 `@Size(max = 30)`으로 **보낸 목록의 길이**만 검사한다. DB에 실제로 몇 개가 남는지는 검사하지 않는다. 30개짜리 요청 두 개가 겹치면 60개가 된다. 이 습관 목록은 7단계에서 대화 프롬프트의 재료가 되므로, 개수 제한이 깨지면 비용 통제도 함께 깨진다.

## 3. 비관적 락: 열쇠를 부모에 건다

### SELECT ... FOR UPDATE

```sql
SELECT * FROM pet WHERE id = 1 AND member_id = 42 FOR UPDATE;
```

`FOR UPDATE`가 붙은 SELECT는 읽은 행에 **쓰기 잠금**을 건다. 같은 행을 `FOR UPDATE`로 읽으려는 다른 트랜잭션은 앞 트랜잭션이 **커밋하거나 롤백할 때까지** 기다린다. 잠금을 따로 푸는 명령은 없다. 트랜잭션이 끝나면 자동으로 풀린다.

"비관적(pessimistic)"이라는 이름은 "충돌이 날 것이라고 비관적으로 가정하고, 일단 막고 본다"는 뜻이다. 반대인 낙관적 락은 7절에서 비교한다.

### 왜 습관이 아니라 반려동물을 잠그나

잠가야 하는 것은 "이 반려동물의 습관 목록"이라는 **집합**이다. 그런데 집합을 직접 잠그는 방법이 마땅치 않다.

- 기존 습관 행을 잠근다: 2절에서 봤듯이 새로 들어올 행은 잠글 수 없다. 습관이 0개면 잠글 행 자체가 없다.
- **부모인 반려동물 행을 잠근다 (선택)**: 반려동물 행은 습관 개수와 상관없이 항상 정확히 하나 있다. "이 반려동물의 습관을 고치려면 먼저 반려동물 행의 잠금을 얻어야 한다"는 규칙을 모두가 지키면, 같은 반려동물에 대한 교체는 자연스럽게 한 줄로 선다.

비유로 말하면 화이트보드의 글씨(습관 한 줄 한 줄)에 자물쇠를 다는 것이 아니라, **회의실 문(반려동물)**에 자물쇠를 다는 것이다. 이처럼 "묶음을 대표하는 하나"에 잠금을 거는 방식은 DDD의 애그리거트 루트(Aggregate Root) 개념과 이어진다. 반려동물과 습관을 하나의 묶음으로 보고, 묶음을 고칠 때는 대표(반려동물)를 거친다.

### 잠근 뒤의 시간표

| 시각 | 요청 A | 요청 B | 커밋된 습관 |
| --- | --- | --- | --- |
| t1 | `SELECT pet ... FOR UPDATE` → 잠금 획득 | | 0 |
| t2 | `DELETE` → 0행, `INSERT` × 5 | | 0 |
| t3 | | `SELECT pet ... FOR UPDATE` → **대기** | 0 |
| t4 | 커밋 (잠금 해제) | | 5 |
| t5 | | 잠금 획득, `DELETE` → **5행 삭제** (A의 커밋이 이제 보임) | 5 |
| t6 | | `INSERT` × 5, 커밋 | **5** |

t5에서 B의 DELETE는 t4 이후에 시작된 새 문장이다. READ COMMITTED는 **문장마다** 그 시점의 커밋된 데이터를 본다. 그래서 A의 5행이 보이고, 지울 수 있다.

## 4. 이 프로젝트의 코드 읽기

### Repository: 잠그는 조회

```java
// PetRepository.java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select p from Pet p where p.id = :id and p.member.id = :memberId")
Optional<Pet> findByIdAndMemberIdForUpdate(@Param("id") Long id, @Param("memberId") Long memberId);
```

- `@Lock(PESSIMISTIC_WRITE)`: Hibernate가 SQL 끝에 데이터베이스에 맞는 잠금 구문을 붙인다. 테스트에서 찍힌 실제 SQL은 이렇다.
  ```sql
  select p1_0.id, ..., p1_0.status, p1_0.updated_at from pet p1_0
  where p1_0.id=? and p1_0.member_id=? for update
  ```
- 조건에 `member.id`가 들어 있다. 잠금 조회도 소유권 검사를 겸한다(02강). 남의 반려동물은 결과가 비어 있어서 **잠그지도 못한다.** 남이 내 반려동물을 잠가 두고 나를 기다리게 만들 수 없다.
- `species`는 함께 읽지 않는다. 습관을 교체할 때 종은 필요 없다(01강).
- 메서드 이름 끝의 `ForUpdate`는 Spring Data가 해석할 수 없는 단어라서 `@Query`를 직접 적었다. 이름에 SQL 구문을 그대로 드러내, 부르는 사람이 "이 조회는 잠근다"는 사실을 모를 수 없게 했다.

### Service: 잠금은 트랜잭션 안에서만 의미가 있다

```java
// PetService.java
@Transactional(propagation = Propagation.MANDATORY)
public Pet getOwnedPetForUpdate(Long memberId, Long petId) {
    return petRepository.findByIdAndMemberIdForUpdate(petId, memberId)
            .orElseThrow(() -> new BusinessException(ErrorCode.PET_NOT_FOUND));
}
```

잠금은 "트랜잭션이 끝날 때" 풀린다. 그렇다면 트랜잭션 없이 이 메서드를 부르면 어떻게 될까? 조회 하나만을 위한 짧은 트랜잭션이 열렸다가 곧바로 닫히고, 잠금도 **얻자마자 풀린다.** 그 뒤의 DELETE와 INSERT는 아무 보호도 받지 못한다. 컴파일도 되고, 에러도 안 나고, 요청을 하나씩 보내는 테스트도 통과한다. 그래서 `MANDATORY`로 "진행 중인 트랜잭션이 없으면 실행하지 않는다"를 강제했다. 전파 속성은 11강에서 자세히 다룬다.

### 잠금을 쓰는 곳

```java
// PetTraitService.java
@Transactional
public PetTraitsResponse replaceTraits(Long memberId, Long petId, List<PetTraitsRequest.Item> items) {
    Pet pet = petService.getOwnedPetForUpdate(memberId, petId);   // ① 열쇠부터
    petTraitRepository.deleteAllByPetId(pet.getId());             // ② 지우고
    ...
    return PetTraitsResponse.from(petTraitRepository.saveAll(traits)); // ③ 다시 쓰고
}                                                                 // ④ 커밋: 열쇠 반납

// PetService.java
@Transactional
public void delete(Long memberId, Long petId) {
    Pet pet = getOwnedPetForUpdate(memberId, petId);              // 삭제도 같은 열쇠
    petTraitRepository.deleteAllByPetId(pet.getId());
    petRepository.delete(pet);
}

@Transactional
public PetResponse update(Long memberId, Long petId, PetUpdateRequest request) {
    Pet pet = getOwnedPetForUpdate(memberId, petId);              // 수정도 같은 열쇠
    pet.update(...);
    return PetResponse.from(pet);
}
```

**같은 데이터를 고치는 모든 쓰기 경로가 같은 열쇠를 쓰지 않으면 잠금은 소용이 없다.** 반려동물 삭제가 잠그지 않는다고 해 보자. 삭제가 습관과 반려동물을 지우는 사이에 습관 교체가 끼어들 수 있다. 그러면 교체는 이미 사라진 반려동물을 가리키는 습관을 INSERT하려다 외래키 위반(500)을 낸다. 삭제도 잠그면 두 요청이 한 줄로 선다.

- 삭제가 먼저: 교체는 기다렸다가 반려동물을 찾지 못해 404 `PET_NOT_FOUND`
- 교체가 먼저: 삭제는 기다렸다가 교체된 습관까지 모두 지움

### 수정(PATCH)이 처음에 빠졌던 이유

이 강의를 처음 쓸 때는 수정을 "잠그지 않는 곳"에 두었다. 이유는 "한 행의 UPDATE라 DB가 알아서 잠근다"였다. 틀린 말은 아니지만 **절반만 본 것**이었다. PR 리뷰(2차)가 빈틈을 짚었다.

```text
수정: 반려동물을 읽음 (잠금 없음) ...
삭제:              잠금 → 습관·반려동물 삭제 → 커밋
수정: ... 값을 바꾸고 커밋 → UPDATE pet ... where id=? → 바뀐 행 0개
```

Hibernate는 UPDATE가 0행이면 "그사이 누가 지웠다"고 보고 `StaleStateException`을 던지고, Spring이 이것을 `ObjectOptimisticLockingFailureException`으로 바꾼다. 처리기가 없어 **500**이 된다. "UPDATE는 DB가 알아서 잠근다"는 것은 UPDATE문이 **실행되는 순간**의 이야기다. 그 전에 읽은 값이 이미 낡았을 수 있다는 점(읽기와 쓰기 사이의 틈)을 놓쳤다. 지금은 수정도 같은 열쇠로 읽는다. 삭제가 먼저 끝나면 수정은 반려동물을 찾지 못해 **404**를 받는다.

두 번째 이득도 있다. 두 수정이 겹칠 때 **앞 요청의 변경이 사라지는 문제(lost update)**다. Hibernate는 기본적으로 UPDATE에 바뀐 칸뿐 아니라 **모든 칸**을 쓴다(실제 SQL: `update pet set adopted_date=?,birth_date=?,breed=?,member_id=?,name=?,...`). A가 이름을, B가 품종을 바꾸는 요청이 겹치고 둘 다 잠금 없이 같은 옛 값을 읽었다면, 나중에 커밋한 B가 옛 이름까지 함께 써서 A의 변경이 사라진다. 수정을 잠그면 B가 A의 커밋 뒤에 읽으므로 두 변경이 모두 남는다.

> **생일 > 입양일이 저장되지는 않는다.** 리뷰는 "각자 상대의 변경 전 값으로 날짜를 검증해 통과하면 잘못된 날짜 조합이 저장된다"고 주장했다. 그렇지 않다. 모든 칸을 쓰기 때문에 최종 상태는 **나중 요청이 검증한 상태 그대로**다. 검증을 통과한 조합만 저장되고, 대신 앞 요청의 변경이 사라진다. 이 차이를 구분하는 것이 중요하다. 같은 "동시에 고치면 이상하다"는 말이라도 데이터가 **깨지는** 것과 변경이 **사라지는** 것은 대응이 다르다.

**잠금 조회에 종을 조인하지 않은 이유 (그리고 정정):** 수정이 쓰는 잠금 조회는 species를 조인하지 않는다. 처음에는 "`FOR UPDATE`가 조인한 종 행까지 잠가서, 같은 종의 모든 수정이 한 줄로 서게 된다"를 이유로 들었다. 2차 리뷰(Gemini)의 경고를 근거로 한 것이었다. 이 이유는 **절반만 맞았다.** PostgreSQL에서 직접 확인한 결과다.

| 실험 (PostgreSQL 17, psql 두 개) | 같은 종의 다른 반려동물을 잠그려는 쪽의 대기 |
| --- | --- |
| 조인 + 순수 `FOR UPDATE` | **2.1초 대기** (종 행이 같이 잠겼다. 종 행을 UPDATE하려는 쪽도 2.1초 대기) |
| 조인 + `FOR UPDATE OF p` | 0.1초 (대기 없음) |
| **Hibernate가 실제로 만드는 SQL**: 조인 + `for no key update of p1_0` | **0.1초 (대기 없음), 종 행 UPDATE도 0.1초** |

`FOR UPDATE`를 순수하게 쓰면 조인한 종 행까지 잠기는 것은 사실이다(리뷰의 경고는 이 기준으로는 맞다. 리뷰는 MySQL/InnoDB를 예로 들었다). 그러나 이 프로젝트의 스택(PostgreSQL + Hibernate)에서는 Hibernate가 `PESSIMISTIC_WRITE`를 `for no key update of p1_0`으로 바꿔서 보낸다. 잠금 범위를 `pet`으로 한정하는 `OF` 절이 자동으로 붙고, 잠금 강도도 더 약한 `NO KEY UPDATE`다. 그래서 **조인해도 종 행은 잠기지 않는다.** 잠긴 반려동물을 가리키는 습관 INSERT도 막히지 않았다(외래키 검사의 `FOR KEY SHARE`와 충돌하지 않는다).

즉 이 프로젝트에서는 조인해도 안전했고, 조인하지 않은 선택 때문에 쿼리가 하나 늘었다(종 단건 SELECT). 그래도 조인하지 않은 채로 두었다.

- 잠금 대상이 `Pet` 한 행뿐이라 읽는 사람이 범위를 걱정하지 않아도 된다.
- DB를 바꾸거나(MySQL 등) Hibernate가 다른 SQL을 만들면 이 안전은 사라진다. 테스트 DB인 H2가 같은 SQL을 만드는지도 확인하지 않았다.
- 쿼리 하나의 비용은 작다. 반려동물 수정은 드물다.

쿼리 하나를 아끼고 싶다면 `join fetch` + 잠금 쿼리를 쓰고, 운영 DB와 같은 DB에서 실제 SQL(`of p1_0`이 붙는지)과 잠금 범위를 먼저 확인한다. 의사결정 기록의 "추후 재검토"에 적어 두었다. 실제로 PATCH가 내는 SQL은 이렇다.

```sql
select ... from pet p1_0 where p1_0.id=? and p1_0.member_id=? for update   -- Pet만 잠금
select ... from species s1_0 where s1_0.id=?                                -- 응답용 종 이름
update pet set ... where id=?
```

대가는 쿼리 하나 증가다. 반려동물 수정은 드물어서 감수했다.

### 잠그지 않는 곳

- **습관 조회(GET)**: 읽기만 한다. 교체가 진행 중이면 커밋되기 전의 목록(이전 목록)을 읽는다. 잠시 낡은 값을 보는 것은 문제가 아니다.
- **반려동물 상세 조회(GET)**: 읽기만 한다. 삭제와 겹치면 삭제 커밋 전의 값을 본다. 잠시 낡은 값을 보는 것은 문제가 아니다.

### 잠금으로도 못 푸는 것

잠금은 요청을 **줄 세울 뿐**이다. 앱 화면에 반려동물 이름이 "뭉치"로 떠 있는 동안 가족이 "몽이"로 바꾸었다고 하자. 내가 품종만 고쳐 저장하면 이름은 그대로 두는 PATCH라 문제없지만, 내가 이름을 "뭉치 2호"로 고치면 가족의 "몽이"를 모르고 덮어쓴다. "내가 보던 화면이 낡았다"는 사실은 잠금이 알려 주지 못한다. 가족 공유(10단계)로 여러 사람이 같은 반려동물을 고치게 되면 `@Version`(7절)과 409 응답을 검토한다. 의사결정 기록의 "추후 재검토"에 적어 두었다.

## 5. 동시성 테스트: 운에 맡기지 않기

### 그냥 동시에 돌리면 안 되는 이유

스레드 두 개를 동시에 출발시키는 테스트는 쉽게 쓸 수 있다. 하지만 두 요청이 **정확히 위험한 순간에** 겹칠지는 운이다. 컴퓨터가 빠르면 A가 다 끝난 뒤에 B가 시작되어 버린다. 그러면 잠금이 없어도 테스트가 통과한다. "통과했다"가 "안전하다"를 뜻하지 않는 테스트는 아무것도 지켜 주지 않는다(08강의 교훈).

### CountDownLatch로 순서를 강제한다

`CountDownLatch`는 "신호를 기다리는 문"이다. `await()`는 문이 열릴 때까지 기다리고, `countDown()`이 문을 연다. 이 문 두 개로 A를 **커밋 직전에 멈춰 세운다.**

```java
// PetTraitConcurrencyTest.java
// A: 바깥 트랜잭션 안에서 교체한다. replaceTraits는 이 트랜잭션에 참여하므로(REQUIRED),
//    바깥이 커밋할 때까지 잠금도, 새로 넣은 5개도 커밋되지 않은 채로 남는다.
Future<?> a = pool.submit(() -> transaction.executeWithoutResult(status -> {
    petTraitService.replaceTraits(memberId, petId, items("A", 5));
    aReplaced.countDown();      // "교체 끝, 아직 커밋 전" 신호
    await(releaseA);            // 테스트가 풀어 줄 때까지 커밋하지 않고 대기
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

assertThat(traits).hasSize(5);
assertThat(traits).allMatch(t -> t.getContent().startsWith("B"));
```

핵심 장치는 세 가지다.

1. **`TransactionTemplate`으로 A의 트랜잭션을 테스트가 쥔다.** `replaceTraits`는 `@Transactional`(기본 `REQUIRED`)이라 바깥 트랜잭션이 있으면 거기에 참여한다. 그래서 `replaceTraits`가 끝나도 커밋되지 않는다. 커밋 시점을 테스트가 정한다.
2. **B가 "기다리는 중"임을 확인한다.** `b.get(500ms)`가 `TimeoutException`을 던진다는 것은 0.5초 동안 B가 끝나지 못했다는 뜻이다. 잠금이 없으면 B는 기다릴 이유가 없어 바로 끝난다.
3. **최종 결과와 "누구의 목록인가"를 함께 본다.** 개수만 보면 우연히 맞을 수도 있다. 남은 5개가 모두 B의 것이어야 "B가 A의 목록을 지우고 자기 목록을 썼다"가 증명된다.

`@Transactional` 테스트(08강)를 쓰지 않은 이유도 여기서 드러난다. 테스트 전체가 하나의 트랜잭션이면 A와 B가 서로 다른 트랜잭션일 수 없다. 그래서 이 테스트는 각 스레드가 자기 트랜잭션을 갖게 하고, 끝난 뒤 데이터를 직접 청소한다.

### 테스트가 정말 지켜 주는지 확인했다

`@Lock` 한 줄을 주석 처리하고 이 테스트를 돌렸다.

```text
EXPERIMENT: B finished without waiting
EXPERIMENT: trait count = 10
Expected size: 5 but was: 10
```

B는 기다리지 않았고, 습관은 실제로 10개가 되었다. 2절의 시간표가 그대로 재현된 것이다. 잠금을 되돌리면 통과한다.

### 수정과 삭제, 수정과 수정도 같은 방식으로

`PetUpdateConcurrencyTest`가 같은 장치(A를 커밋 직전에 세우고 B를 보낸다)로 두 경우를 확인한다.

1. **삭제가 끝나기 전의 수정은 기다렸다가 404를 받는다.** A가 `delete`까지 마치고 멈춘 사이 B가 `update`를 부르면, B는 0.5초 안에 끝나지 못하고(`TimeoutException`), A가 커밋한 뒤에 `PET_NOT_FOUND`로 끝난다.
2. **두 수정이 겹쳐도 서로의 변경을 덮어쓰지 않는다.** A가 이름을, B가 품종을 바꾸면 최종 결과에 두 변경이 모두 있어야 한다.

수정의 잠금(`getOwnedPetForUpdate` → `getOwnedPet`)을 잠시 되돌리고 돌려 보니 두 테스트가 모두 실패했다. 첫 번째는 리뷰가 예고한 그대로의 오류였다.

```text
ObjectOptimisticLockingFailureException: Unexpected row count (expected row count 1 but was 0)
  [update pet set adopted_date=?,birth_date=?,breed=?,member_id=?,name=?,passed_date=?,species_id=?,status=?,updated_at=? where id=?]
```

테스트가 잠금을 지켜 주는지 확인하는 방법은 07강의 "일부러 망가뜨려 보기"와 같다. 습관 교체 테스트(위)와 합쳐 이 프로젝트의 세 쓰기 경로(교체, 삭제, 수정)가 모두 이렇게 확인되었다.

## 6. 흔한 함정

1. **트랜잭션 밖에서 잠그기.** 4절에서 본 대로 잠금이 곧바로 풀린다. 이 프로젝트는 `MANDATORY`로 막았다.
2. **일부 경로만 잠그기.** 같은 데이터를 쓰는 경로 중 하나라도 잠금 없이 쓰면, 그 경로로 경쟁 조건이 다시 열린다. 2차에서 사진이나 앨범이 반려동물에 딸린 목록을 "교체"하게 되면 같은 열쇠를 쓰는지 확인한다.
3. **잠근 채로 오래 일하기.** 잠금을 쥐고 외부 API(이미지 생성, 결제)를 부르면, 그 시간 동안 같은 반려동물에 대한 모든 쓰기가 줄을 선다. 잠금 구간은 DB 작업만큼 짧게 유지한다.
4. **잠금 대기 한도를 모르기.** PostgreSQL은 기본 설정에서 잠금을 **무한정** 기다린다(`lock_timeout = 0`). 처음에는 잠금 구간이 짧아 그대로 두었지만, 세 번째 리뷰를 반영하며 모든 잠금 조회에 3초 한도(`LockTimeouts`)를 걸었고, 한도를 넘기면 409 `CONCURRENT_REQUEST`로 응답한다(15강). H2도 기본 대기 한도가 있다(실험에서 약 2초). 동시성 테스트는 이 한도들보다 훨씬 짧게(0.5초) 기다리도록 짰다.
5. **교착 상태(deadlock).** A가 반려동물 1 → 2 순서로, B가 2 → 1 순서로 잠그면 서로를 영원히 기다린다. DB가 감지해 한쪽을 실패시킨다. 여러 행을 잠가야 한다면 **항상 같은 순서(예: id 오름차순)**로 잠근다. 이 강의를 쓸 때는 "반려동물 하나만 잠그므로 생기지 않는다"고 적었는데, 틀렸다. 행 하나만 명시적으로 잠가도 **DELETE가 거는 잠금**까지 따지면 탈퇴(습관 → 반려동물)와 반려동물 삭제(반려동물 → 습관)가 반대 순서였고, 실제로 데드락이 재현되었다. 세 번째 리뷰가 찾아냈고, 잠금 순서를 "회원 → 반려동물 → 습관"으로 통일해 고쳤다(15강).
6. **같은 클래스 안에서 부르면 어노테이션이 무시된다.** `PetService.delete`와 `update`가 같은 클래스의 `getOwnedPetForUpdate`를 부를 때는 스프링 프록시를 거치지 않는다. 그래서 그 호출에는 `MANDATORY` 검사가 적용되지 않는다. `delete`에 `@Transactional`이 있어 문제는 없지만, "어노테이션을 붙였으니 항상 적용된다"고 믿으면 안 된다(11강).

## 7. 대안과 비교

| 방법 | 동작 | 이 문제에서 |
| --- | --- | --- |
| `synchronized` / `ReentrantLock` | 한 JVM 안의 스레드를 줄 세운다 | 서버가 두 대가 되면 소용없다. 서버 1의 자물쇠를 서버 2는 모른다 |
| 낙관적 락 (`@Version`) | 잠그지 않고, 커밋 때 "내가 읽은 뒤 바뀌었나?"를 버전 번호로 확인해 충돌이면 실패 | 습관 교체는 `pet` 행을 바꾸지 않아 버전이 오르지 않는다. 억지로 올려야 하고, 충돌 시 재시도를 누군가 처리해야 한다. 충돌이 드물고 읽기가 많은 곳(PATCH의 lost update)에 더 어울린다 |
| 유니크 제약 | DB가 중복을 거부 | 습관은 같은 내용을 여러 번 적을 수 있는 목록이라 걸 만한 키가 없다 |
| 격리 수준 `SERIALIZABLE` | DB가 "차례로 실행한 것과 같은 결과"를 보장, 아니면 한쪽을 실패시킴 | 정확하지만 실패한 트랜잭션을 재시도하는 코드가 필요하고, 전체 성능에 영향을 준다 |
| 분산 락 (Redis, PostgreSQL advisory lock) | DB 행과 무관한 이름 있는 자물쇠 | 잠글 행이 없거나 여러 서비스에 걸칠 때 쓴다. 지금은 잠글 행(`pet`)이 있어 과하다 |
| 멱등 키 (Idempotency-Key 헤더) | 같은 키의 요청은 한 번만 처리 | "같은 요청의 재시도"는 막지만, 내용이 다른 두 요청(가족 두 명)은 못 막는다 |
| **비관적 락 `PESSIMISTIC_WRITE` (선택)** | 부모 행을 잠가 같은 반려동물의 쓰기를 줄 세움 | 잠글 행이 항상 있고, 잠금 구간이 짧고, 재시도 코드가 필요 없다 |

고르는 기준을 한 줄로 줄이면 이렇다. **충돌이 잦거나, 충돌하면 안 되는 작업이면 비관적 락. 충돌이 드물고 실패 후 재시도가 자연스러우면 낙관적 락.** 습관 교체는 "같은 사람의 두 번 클릭"처럼 거의 동시에 오는 충돌이 대표 상황이라 비관적 락이 맞다.

## 직접 해 보기

1. `PetRepository.findByIdAndMemberIdForUpdate`의 `@Lock` 줄을 주석 처리하고 `./gradlew test --tests '*PetTraitConcurrencyTest'`를 돌려 보자. 어느 단계에서 실패하는가? 실패 메시지를 읽고 되돌리자.
2. 1번 상태에서 `b.get(500ms)` 확인을 잠시 지우고 다시 돌려 보자. 습관이 몇 개 남는가? 2절의 시간표와 맞춰 보자.
3. `spring.jpa.show-sql=true`로 습관 교체 API를 호출해 보자. `for update`가 붙은 SELECT가 언제 찍히는가? 습관 조회(GET)에서는 어떤 SELECT가 찍히는가?
4. 동시성 테스트에서 A를 `transaction.executeWithoutResult(...)`로 감싸지 않고 `replaceTraits`를 바로 부르도록 바꿔 보자(신호와 대기는 그대로 둔다). 잠금은 그대로인데 테스트가 실패한다. 왜 그런가? A의 잠금은 언제 풀렸는가?
5. `PetService.update`의 `getOwnedPetForUpdate`를 `getOwnedPet`으로 되돌리고 `PetUpdateConcurrencyTest`를 돌려 보자. 두 테스트가 각각 어떻게 실패하는가? 하나는 500에 해당하는 예외, 다른 하나는 변경 하나가 사라진다. 어느 것이 어느 테스트인지 맞춰 보고, 되돌리자.
6. 생각해 보기: 2차에서 "앨범의 사진 순서 바꾸기"를 "기존 순서를 모두 지우고 새로 저장"으로 만든다면, 어떤 행을 잠가야 할까?
