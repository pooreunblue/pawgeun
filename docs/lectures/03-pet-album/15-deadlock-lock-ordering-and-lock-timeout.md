# 15. 데드락과 잠금 순서, 락 타임아웃: 회원 탈퇴를 다른 작업과 줄 세우기

> 이 강의 한 줄 요약: **두 트랜잭션이 같은 행들을 서로 반대 순서로 잠그면 서로를 영원히 기다린다(데드락). 막는 방법은 "모든 경로가 같은 순서로 잠근다" 하나뿐이다. 그 순서를 지켜도 기다림 자체는 남으므로, 얼마나 기다릴지(락 타임아웃)와 끝내 못 얻었을 때 무엇을 응답할지(409)도 정해야 한다.**

이 강의는 PR #8의 세 번째 자동 리뷰(Gemini)의 1-①, 1-②를 반영하면서 배운 것을 정리한다. 12강에서 "고치지 않는다"고 했던 등록↔탈퇴 경쟁도 이번에 같은 해법으로 고쳤다. 이 강의의 모든 결과는 H2와 PostgreSQL 17에서 직접 돌려 본 것이다.

## 1. 왜 필요한가: 데드락이 실제로 났다

### 리뷰가 지적한 두 경로

```java
// 탈퇴 리스너 (수정 전)
public void onMemberDeleted(MemberDeletedEvent event) {
    petTraitRepository.deleteAllByMemberId(event.memberId());   // ① 습관 행들을 지우며 잠금
    petRepository.deleteAllByMemberId(event.memberId());        // ② 반려동물 행들을 지우며 잠금
}

// 반려동물 삭제
public void delete(Long memberId, Long petId) {
    Pet pet = getOwnedPetForUpdate(memberId, petId);            // ① 반려동물 행 잠금
    petTraitRepository.deleteAllByPetId(pet.getId());           // ② 습관 행들을 지우며 잠금
    petRepository.delete(pet);
}
```

DELETE도 지우는 행을 잠근다. 그래서 두 경로는 이렇게 잠근다.

| 경로 | 첫 번째로 잠그는 것 | 두 번째로 잠그는 것 |
| --- | --- | --- |
| 탈퇴 | 습관 | 반려동물 |
| 반려동물 삭제 | 반려동물 | 습관 |

순서가 반대다. 같은 회원이 탈퇴와 반려동물 삭제를 거의 동시에 보내면 이렇게 될 수 있다.

```text
A(탈퇴):        습관 삭제(습관 잠금 ✓) ───────────────▶ 반려동물 삭제 ⏳ (B가 쥔 반려동물을 기다림)
B(반려동물 삭제):         반려동물 잠금 ✓ ──▶ 습관 삭제 ⏳ (A가 쥔 습관을 기다림)
```

A는 B를, B는 A를 기다린다. 어느 쪽도 먼저 놓지 않으므로 영원히 끝나지 않는다. 이것이 **데드락(deadlock, 교착 상태)**이다.

### 비유: 좁은 골목의 두 자동차

한 줄짜리 골목 양쪽 끝에서 두 차가 동시에 들어왔다. 둘 다 "상대가 비켜야 지나갈 수 있다." 둘 다 후진하지 않으면 영원히 서 있다. 해결책은 "이 골목은 북쪽에서 남쪽으로만 다닌다"라는 일방통행 규칙이다. 모두가 같은 방향으로만 들어가면 마주칠 일이 없다. 잠금에서는 이것이 **잠금 순서**다.

### 직접 재현한 결과

임시 테스트로 두 경로의 SQL을 위 그림 순서대로 겹쳐 실행했다(latch로 순서를 강제했다. 09강 5절).

| DB | 결과 |
| --- | --- |
| H2 | 23ms 만에 한쪽 실패: `Transaction 2 has been chosen as a deadlock victim` |
| PostgreSQL 17 | 약 1초 뒤 한쪽 실패: `ERROR: deadlock detected` |

DB는 데드락을 스스로 찾아낸다. 서로 기다리는 고리를 발견하면 한쪽(희생자, victim)을 골라 실패시키고 나머지는 계속 진행시킨다. PostgreSQL은 잠금을 기다린 지 `deadlock_timeout`(기본 1초)이 지나면 고리가 있는지 검사한다. 그래서 약 1초가 걸렸다.

스프링은 이 실패를 `CannotAcquireLockException`으로 바꿔 준다. 수정 전 코드에서는 이 예외를 처리하는 곳이 없어서 **500**이 되었다. 데이터는 깨지지 않는다(희생자의 트랜잭션은 통째로 롤백된다). 그래도 사용자는 서버 오류를 본다.

## 2. 동작 원리: 데드락의 조건과 잠금 순서

### 데드락이 생기는 네 조건

데드락은 아래 네 조건이 **모두** 성립할 때 생긴다(컴퓨터 과학의 Coffman 조건).

1. **상호 배제**: 한 행의 쓰기 잠금은 한 트랜잭션만 쥔다.
2. **점유 대기**: 잠금을 쥔 채로 다른 잠금을 기다린다.
3. **비선점**: 남이 쥔 잠금을 빼앗을 수 없다.
4. **순환 대기**: A가 B를, B가 A를(또는 A→B→C→A) 기다리는 고리가 있다.

1~3은 DB 잠금의 본성이라 바꿀 수 없다. 바꿀 수 있는 것은 4번이다. **모든 트랜잭션이 같은 순서로 잠그면** 고리가 생길 수 없다. 내가 쥔 것보다 "앞" 순서인 잠금은 절대 기다리지 않으므로, 기다림은 항상 한 방향으로만 흐른다.

### 이 프로젝트의 순서: 회원 → 반려동물 → 습관

데이터의 소유 관계 그대로다. 부모를 먼저, 자식을 나중에 잠근다.

| 경로 | 회원 | 반려동물 | 습관 |
| --- | --- | --- | --- |
| 탈퇴 | ① 잠금 | ② 잠금 → ④ 삭제 | ③ 삭제 |
| 등록 | ① 잠금 | ② INSERT | - |
| 반려동물 삭제 | - | ① 잠금 → ③ 삭제 | ② 삭제 |
| 습관 교체 | - | ① 잠금 | ② 삭제 → INSERT |
| 반려동물 수정 | - | ① 잠금 → UPDATE | - |

모든 경로가 표의 왼쪽에서 오른쪽으로만 잠근다. 오른쪽(자식)을 쥔 채 왼쪽(부모)을 기다리는 경로가 없다. 그래서 고리가 생길 수 없다.

탈퇴 리스너는 습관을 지우기 **전에** 이 회원의 반려동물 행을 먼저 잠그도록 바뀌었다. 삭제 순서(습관 → 반려동물)는 외래키 때문에 그대로지만, **잠그는 순서**는 반려동물이 먼저다. "지우는 순서"와 "잠그는 순서"는 다를 수 있다는 점이 핵심이다.

### 같은 단계의 여러 행: id 순서

탈퇴는 반려동물 여러 마리를 한꺼번에 잠근다. 다른 요청도 여러 반려동물을 잠근다면 행끼리의 순서도 맞아야 한다. 09강 함정 5번의 "1 → 2 대 2 → 1" 문제다. 그래서 탈퇴의 잠금 조회는 `order by p.id`로 **id 오름차순**으로 잠근다. 지금은 여러 반려동물을 잠그는 경로가 탈퇴 하나뿐이지만, 규칙으로 정해 두면 나중에 생길 경로도 같은 방향을 따르면 된다.

## 3. 등록↔탈퇴: 회원 행에서 줄 세우기

12강에서 본 경쟁도 같은 표로 풀린다. 탈퇴와 등록이 둘 다 **회원 행**을 먼저 잠그면 둘은 회원 행 앞에서 줄을 선다.

| 먼저 온 쪽 | 나중 온 쪽이 겪는 일 | 결과 |
| --- | --- | --- |
| 탈퇴 | 등록은 회원 잠금에서 기다린다. 탈퇴가 커밋되면 회원 행이 없어 `MEMBER_NOT_FOUND`(404) | 탈퇴 성공, 등록 404 |
| 등록 | 탈퇴는 회원 잠금에서 기다린다. 등록이 커밋되면 리스너가 **방금 등록된 반려동물까지** 지운다 | 둘 다 성공 |

12강에서는 두 순서 모두 한쪽이 500으로 실패했다. 이제는 500이 없다.

### 탈퇴만 잠그면 안 되는 이유: PostgreSQL의 잠금 강도

"탈퇴가 회원 행을 잠그면, 등록의 INSERT가 외래키 검사에서 막히지 않을까?"라고 생각할 수 있다. PostgreSQL에서는 **막히지 않는다.** 실험에서 Hibernate가 만든 SQL을 보면 이유가 보인다.

| JPA 잠금 | PostgreSQL SQL | 의미 |
| --- | --- | --- |
| `PESSIMISTIC_WRITE` | `FOR NO KEY UPDATE` | "이 행을 고칠 것이다. 단, 키(id)는 바꾸지 않는다" |
| `PESSIMISTIC_READ` | `FOR SHARE` | "이 행을 읽는 동안 아무도 고치지 마라" |
| (외래키 검사가 자동으로) | `FOR KEY SHARE` | "이 행의 키가 사라지지만 않으면 된다" |

PostgreSQL의 행 잠금은 네 단계이고, `FOR NO KEY UPDATE`와 `FOR KEY SHARE`는 **서로 충돌하지 않는다.** 그래서 탈퇴가 `PESSIMISTIC_WRITE`로 회원을 잠가도, 등록의 INSERT(외래키 검사의 `FOR KEY SHARE`)는 그냥 지나간다. 등록도 회원 행을 명시적으로 잠가야 둘이 부딪힌다. 이 프로젝트는 두 경로가 같은 메서드(`MemberService.getByIdForUpdate`)를 쓴다.

PostgreSQL이 이렇게 잠금을 잘게 나눈 데는 이유가 있다. 부모 행의 다른 칸(예: 닉네임)을 고치는 동안에도 자식 INSERT가 막히지 않게 하려는 것이다. 동시성에는 좋지만, "부모를 잠갔으니 자식 INSERT도 막히겠지"라는 직관과는 다르다.

### 기다린 뒤 사라진 행: 404가 되는 원리

등록이 회원 잠금을 기다리는 동안 탈퇴가 커밋되면 회원 행이 지워진다. 기다리던 `SELECT ... FOR UPDATE`는 깨어난 뒤 어떻게 될까? 테스트에서 확인한 결과, 두 DB 모두 **빈 결과**를 돌려주었다. 그래서 `orElseThrow`가 `MEMBER_NOT_FOUND`를 던진다. PostgreSQL은 READ COMMITTED에서 잠금을 기다린 뒤 그 행을 **다시 확인**하고, 조건에 맞지 않거나 지워졌으면 결과에서 뺀다. H2도 같은 결과였다.

## 4. 이 프로젝트의 코드 읽기

### 회원 잠금

```java
// MemberRepository.java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@QueryHints(@QueryHint(name = LockTimeouts.HINT, value = LockTimeouts.DEFAULT_MILLIS))
@Query("select m from Member m where m.id = :id")
Optional<Member> findByIdForUpdate(@Param("id") Long id);
```

```java
// MemberService.java
@Transactional(propagation = Propagation.MANDATORY)
public Member getByIdForUpdate(Long id) {
    return memberRepository.findByIdForUpdate(id)
            .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
}

@Transactional
public void delete(Long id) {
    Member member = memberRepository.findByIdForUpdate(id)    // ① 회원
            .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
    eventPublisher.publishEvent(new MemberDeletedEvent(id));  // ② 반려동물 → ③ 습관 (리스너)
    memberRepository.delete(member);
}
```

`getByIdForUpdate`의 `MANDATORY`는 `getOwnedPetForUpdate`와 같은 이유다(09강 4절). 트랜잭션 밖에서 잠그면 잠금이 곧바로 풀린다. `PetService.register`(다른 빈)가 부를 때는 프록시를 거쳐 검사된다. `MemberService.delete`는 같은 클래스 안이라 검사되지 않는 호출이 될 것이므로 이 메서드를 부르지 않고 리포지토리를 직접 부른다(14강).

```java
// PetService.register
Member owner = memberService.getByIdForUpdate(memberId);
```

### 탈퇴 리스너: 반려동물을 먼저 잠근다

```java
// PetRepository.java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@QueryHints(@QueryHint(name = LockTimeouts.HINT, value = LockTimeouts.DEFAULT_MILLIS))
@Query("select p.id from Pet p where p.member.id = :memberId order by p.id")
List<Long> lockIdsByMemberId(@Param("memberId") Long memberId);
```

```java
// PetService.java
@EventListener
@Transactional(propagation = Propagation.MANDATORY)
public void onMemberDeleted(MemberDeletedEvent event) {
    petRepository.lockIdsByMemberId(event.memberId());          // 반려동물 먼저 잠근다
    petTraitRepository.deleteAllByMemberId(event.memberId());   // 그다음 습관 삭제
    petRepository.deleteAllByMemberId(event.memberId());        // 반려동물 삭제
}
```

돌려받은 id 목록은 쓰지 않는다. 이 조회는 **잠그기 위해서만** 부른다. 실제 SQL은 이렇다.

```text
H2:          select p1_0.id from pet p1_0 where p1_0.member_id=? order by p1_0.id for update wait 3
PostgreSQL:  select p1_0.id from pet p1_0 where p1_0.member_id=? order by p1_0.id for no key update of p1_0
```

id만 고르는 조회에도 잠금 절이 제대로 붙는다.

### 왜 엔티티가 아니라 id만 잠그나: 구현하다 만난 버그

처음에는 `List<Pet> findAllByMemberIdForUpdate(...)`처럼 엔티티를 잠그는 조회를 썼다. 그러자 탈퇴 테스트가 모두 실패했다.

```text
TransientPropertyValueException: Persistent instance of 'Pet' references an unsaved transient
instance of 'Member' (persist the transient instance before flushing)
```

순서를 따라가면 이렇다.

1. 잠금 조회가 반려동물 엔티티를 **영속성 컨텍스트(07강의 작업대)에 올렸다.**
2. 일괄 삭제(`@Modifying` 쿼리)는 영속성 컨텍스트를 거치지 않고 DB에서 바로 지운다. 작업대 위의 반려동물 엔티티는 그대로 남는다.
3. `memberRepository.delete(member)`가 회원 엔티티를 "삭제 예정"으로 바꾼다.
4. 커밋 직전 flush 때 Hibernate가 작업대를 검사한다. "관리 중인 반려동물이 삭제 예정인 회원을 가리킨다"며 거부한다.

`PetTraitRepository.deleteAllByPetId`의 주석이 이미 경고하던 함정이다. "일괄 삭제 전에 같은 트랜잭션에서 엔티티를 읽어 두지 않는다(캐시와 DB가 어긋난다)." 잠금 조회도 "읽기"라는 점을 놓쳤다. 해법은 엔티티를 작업대에 올리지 않는 것, 곧 **id만 고르는 조회로 잠그는 것**이다. `entityManager.detach`나 `@Modifying(clearAutomatically = true)`로 작업대를 비우는 방법도 있지만, 후자는 회원 엔티티까지 작업대에서 내려 버린다. id 조회가 가장 단순했다.

### 일괄 삭제가 여전히 정확한 이유

잠근 반려동물의 id를 쓰지 않고 `deleteAllByMemberId`(회원 id로 지움)를 그대로 쓴다. 회원 행을 이미 잠갔으므로 탈퇴 도중 이 회원의 반려동물이 새로 생길 수 없다(등록은 회원 잠금에서 기다린다). 그래서 "잠근 반려동물"과 "회원 id로 지우는 반려동물"이 같다. 리뷰 2-①은 `IN (서브쿼리)`를 id 목록으로 바꾸라고 했지만, 이것은 MySQL 실행 계획에 대한 우려라서 반영하지 않았다.

## 5. 락 타임아웃: 얼마나 기다릴 것인가

### 왜 필요한가

잠금 순서를 지키면 데드락은 없어지지만 **기다림**은 남는다. A가 반려동물을 잠그고 오래 일하면 B는 그만큼 기다린다. PostgreSQL은 기본 설정(`lock_timeout = 0`)에서 **무한정** 기다린다. 기다리는 동안 B의 요청 스레드와 DB 커넥션이 묶인다. 이런 요청이 쌓이면 커넥션 풀(기본 10개)이 바닥나 **관계없는 요청까지** 멈춘다. 기다림에 상한을 두는 이유다.

### 쓰는 법과 실제 SQL

```java
// global/persistence/LockTimeouts.java
public static final String HINT = "jakarta.persistence.lock.timeout";
public static final String DEFAULT_MILLIS = "3000";
```

어노테이션 값은 컴파일 시점 상수 문자열이어야 해서 숫자가 아니라 문자열로 두었다. 세 잠금 조회(`findByIdForUpdate`, `findByIdAndMemberIdForUpdate`, `lockIdsByMemberId`)가 이 상수를 쓴다.

리뷰는 MySQL을 예로 들었다. 이 프로젝트에서 이 힌트가 정말 동작하는지 따로 확인했다.

| DB | Hibernate가 만든 SQL | 결과 (1초 힌트로 실험) |
| --- | --- | --- |
| H2 | `... for update wait 1` | 약 1초 뒤 실패 |
| PostgreSQL 17 | `select current_setting('lock_timeout', true)` → `set local lock_timeout = 1000` → `... for no key update of m1_0` → 원래 값으로 되돌리는 `set local` | 1,015ms 뒤 `canceling statement due to lock timeout` |

PostgreSQL에는 "이 SELECT만 N초 기다려라"라는 문법이 없다. 그래서 Hibernate는 트랜잭션 안에서만 유효한 설정(`set local`)을 바꿨다가 되돌린다. 그 대가로 **잠금 조회 한 번마다 SQL이 3개 더 나간다.** 잠금 조회는 쓰기 요청에서만 한 번씩 쓰이므로 감수했다.

### 3초로 정한 이유

잠금을 쥐는 작업(수정, 삭제, 습관 교체, 탈퇴)은 모두 DB 작업 몇 개로 끝나서 보통 수십 ms 안에 끝난다. 3초를 기다려도 못 얻었다면 비정상(잠금을 쥔 채 멈춘 요청, 예상 못 한 긴 작업)으로 보고 끊는 편이 낫다. 정답이 있는 값은 아니다. 운영 지표(잠금 대기 시간)를 보고 조정한다.

### 다른 방식과 비교

| 방법 | 범위 | 장점 | 단점 |
| --- | --- | --- | --- |
| **잠금 조회마다 `@QueryHints` (선택)** | 비관적 락 조회 | 코드에서 보인다. H2와 PostgreSQL에서 같은 의미로 동작해 테스트할 수 있다 | PostgreSQL에서 SQL 3개 추가. DELETE·외래키 검사의 대기에는 적용되지 않는다 |
| PostgreSQL 연결 옵션 `lock_timeout` | 모든 문장 | 빠진 곳이 없다. 추가 SQL이 없다 | PostgreSQL 전용이라 H2 테스트로 확인할 수 없다 |
| `NOWAIT` (힌트 값 0) | 해당 조회 | 기다리지 않고 바로 실패 | 잠깐만 기다리면 될 요청까지 실패한다 |
| `SKIP LOCKED` | 해당 조회 | 잠긴 행을 건너뛴다 | 작업 큐에 맞는 방식이다. "이 반려동물"을 다루는 여기에는 맞지 않는다 |

잠금 순서를 통일했으므로 기다림은 대부분 각 경로의 **첫 잠금 조회**에서 생긴다. 그래서 잠금 조회에만 거는 방식으로 충분하다고 판단했다.

## 6. 잠금 실패의 응답: 409 `CONCURRENT_REQUEST`

데드락의 희생자가 되거나 타임아웃이 지나면 스프링은 `CannotAcquireLockException`을 던진다. 이것은 `PessimisticLockingFailureException`의 하위 클래스다.

```java
// GlobalExceptionHandler.java
@ExceptionHandler(PessimisticLockingFailureException.class)
public ResponseEntity<ErrorResponse> handleLockFailure(PessimisticLockingFailureException e) {
    log.warn("잠금 획득 실패: {}", e.getMostSpecificCause().getMessage());
    return ResponseEntity.status(ErrorCode.CONCURRENT_REQUEST.getStatus())
            .body(ErrorResponse.of(ErrorCode.CONCURRENT_REQUEST));
}
```

- **409 Conflict**: "같은 대상에 대한 다른 요청과 겹쳤다. 다시 시도하면 된다." 앱은 `code`가 `CONCURRENT_REQUEST`이면 잠시 후 재시도하거나 안내 문구를 보여 줄 수 있다.
- **503이 아닌 이유**: 503은 서버 전체가 바쁘다는 뜻에 가깝다. 이 상황은 한 회원의 요청끼리 겹친 것이다.
- **warn 로그**: 서버 버그는 아니지만, 자주 나면 잠금 순서나 잠금을 쥐는 시간에 문제가 있다는 신호다. 그래서 기록은 남긴다. 메시지에는 DB가 준 원인(`deadlock detected` 등)만 싣고, 응답에는 싣지 않는다.
- **낙관적 락 예외는 잡지 않는다**: `ObjectOptimisticLockingFailureException`(09강에서 본 "Unexpected row count")은 잠금을 쓰는 지금 나면 안 되는 예외다. 나면 500과 오류 로그로 드러나게 두었다. 상위 클래스(`ConcurrencyFailureException`)로 한꺼번에 잡으면 이런 버그까지 409로 묻힌다.

### 예외 변환은 저장소를 거칠 때만 일어난다

실험 중에 알게 된 점이다. `EntityManager`를 직접 써서 잠금을 걸면 스프링이 예외를 바꾸지 않는다. 그러면 Hibernate의 `LockTimeoutException` 같은 예외가 그대로 나와서 이 핸들러에 걸리지 않는다. 스프링의 예외 변환은 `@Repository`(Spring Data 저장소 포함) 프록시가 해 준다. 이 프로젝트는 잠금을 모두 저장소 메서드로 걸어서 문제가 없다.

## 7. 테스트: 고친 것이 정말 지켜지는지

`MemberWithdrawalConcurrencyTest`에 네 테스트를 두었다. latch로 순서를 강제하는 방식은 09강과 같다.

| 테스트 | 순서 강제 방법 | 확인하는 것 |
| --- | --- | --- |
| `탈퇴가_끝나기_전의_등록은_기다렸다가_회원_없음을_받는다` | 탈퇴를 커밋 직전에 멈춤 → 등록 | 등록이 0.5초 안에 끝나지 않음(대기), 탈퇴 후 `MEMBER_NOT_FOUND`, 남은 데이터 없음 |
| `등록이_끝나기_전의_탈퇴는_기다렸다가_새_반려동물까지_지운다` | 등록을 커밋 직전에 멈춤 → 탈퇴 | 탈퇴가 대기, 둘 다 성공, 남은 데이터 없음 |
| `반려동물_삭제가_잠근_사이의_탈퇴는_데드락_없이_둘_다_끝난다` | 반려동물 삭제를 **잠근 직후**에 멈춤 → 탈퇴 | 탈퇴가 습관에 손대기 전에 대기, 둘 다 성공 |
| `잠금을_3초_넘게_기다리면_409를_받는다` | 반려동물을 잠근 채 놓지 않음 → `PATCH` | 409 `CONCURRENT_REQUEST`, 2.5초 이상 기다림, 이름은 그대로 |

세 번째 테스트는 `PetService.delete`의 본문(잠금 → 습관 삭제 → 반려동물 삭제)을 테스트 안에 풀어 썼다. 서비스 메서드는 중간에 멈출 수 없어서, "잠근 직후"라는 정확한 시점을 만들려면 이 방법밖에 없다. 서비스 본문이 바뀌면 이 테스트도 맞춰 고쳐야 한다.

### 하나씩 되돌려 보기

07강의 "일부러 망가뜨려 보기"를 이번에는 수정 하나씩 했다(H2).

| 되돌린 것 | 실패한 테스트 |
| --- | --- |
| 아무것도 고치지 않은 원래 코드 | 4개 모두. 세 번째는 실제 데드락(`deadlock victim`)으로 실패 |
| 탈퇴 리스너의 반려동물 잠금만 제거 | 세 번째(데드락) |
| 등록의 회원 잠금만 제거 | 첫 번째, 두 번째 |
| 탈퇴의 회원 잠금만 제거 | 첫 번째, 두 번째 |
| 반려동물 잠금 조회의 타임아웃 힌트만 제거 | 네 번째. H2 자체의 기본 대기 한도(약 2초)로 409가 2,033ms 만에 와서 "2.5초 이상" 검사에 걸렸다 |

각 수정이 각자의 테스트로 지켜진다는 뜻이다. 전체 테스트(71개)는 H2와 PostgreSQL 17 모두에서 통과했다. "수정 전 코드에서 실패"와 "하나씩 되돌리기"는 H2에서만 확인했다. 타임아웃 힌트를 빼고 PostgreSQL에서 돌리면 네 번째 테스트는 끝나지 않고 계속 기다릴 것이다(기본값이 무한 대기라서). 돌려 보지는 않았다.

## 8. 흔한 함정

1. **"지우는 순서"와 "잠그는 순서"를 같은 것으로 생각하기.** 외래키 때문에 자식부터 지워야 해도, 잠금은 부모부터 걸 수 있다. 이번 수정의 핵심이다.
2. **한 경로만 고치기.** 잠금 순서는 **모든** 경로가 지켜야 의미가 있다. 2차에서 사진·앨범이 생기면 "회원 → 반려동물 → 사진" 순서를 지키는지 확인해야 한다. 표(2절)에 새 행을 추가하면서 검토하면 된다.
3. **부모를 잠갔으니 자식 INSERT도 막힌다고 믿기.** PostgreSQL에서 `FOR NO KEY UPDATE`는 외래키 검사를 막지 않는다(3절). 막고 싶은 쪽도 같은 잠금을 명시적으로 걸어야 한다.
4. **잠금 조회로 엔티티를 올린 뒤 일괄 삭제하기.** 영속성 컨텍스트와 DB가 어긋나 flush 때 실패한다(4절).
5. **데드락 예외를 "일어날 수 없는 일"로 두기.** 순서를 지켜도 예상 못 한 경로(DB 내부의 인덱스 잠금, 다른 팀의 배치 작업)에서 데드락은 생길 수 있다. 처리 코드(409)와 로그는 남겨 둔다.
6. **타임아웃 없이 잠그기.** 한 요청이 멈추면 그 행을 기다리는 요청이 모두 멈추고, 커넥션 풀까지 바닥날 수 있다.
7. **재시도를 서버에서 무작정 하기.** 409를 받은 요청을 서버가 자동으로 재시도하면, 겹친 요청이 많을 때 부하가 더 커진다. 재시도는 횟수 제한과 간격(지수 백오프)이 있어야 한다. 이 프로젝트는 재시도를 클라이언트 판단에 맡겼다.

## 9. 대안과 비교

| 방법 | 데드락 | 등록↔탈퇴 | 비용 |
| --- | --- | --- | --- |
| 아무것도 안 함 | 500 | 500 | 없음 |
| 예외만 409로 바꿈 | 409 | 409 (무결성 예외까지 바꿔야 함) | 작다. 요청은 여전히 실패한다 |
| 모든 반려동물 쓰기 경로가 회원 행을 잠금 | 해결 | 해결 | 회원 한 명의 모든 쓰기가 한 줄로 선다. 바꿀 경로가 많다 |
| **탈퇴·등록만 회원을 잠그고, 탈퇴는 반려동물을 먼저 잠금 (선택)** | 해결 | 해결 | 탈퇴에 잠금 조회 1회 추가 |
| 낙관적 락(`@Version`) | 해당 없음(잠그지 않음) | 해결 못 함(INSERT 경쟁) | 충돌 시 재시도 |
| 탈퇴를 "표시 후 나중에 삭제"로 | 회피 | 회피 | 구조 변경. "바로 지운다" 원칙과 다르다 |
| `SERIALIZABLE` 격리 수준 | DB가 직렬화 실패로 끊음 | 끊음 | 모든 트랜잭션에 영향. 재시도 필수 |

## 직접 해 보기

1. `PetService.onMemberDeleted`의 `petRepository.lockIdsByMemberId(...)` 줄을 지우고 `MemberWithdrawalConcurrencyTest`를 돌려 보자. 어떤 테스트가 어떤 메시지로 실패하는가? H2의 데드락 메시지를 직접 확인하자. 되돌리자.
2. `lockIdsByMemberId`를 `List<Pet>`을 돌려주는 엔티티 잠금 조회로 바꾸고 `PetApiTest`의 탈퇴 테스트를 돌려 보자. `TransientPropertyValueException`을 직접 보자. 예외 메시지의 "unsaved transient instance"가 왜 회원을 가리키는지 4절의 순서로 설명해 보자.
3. `MemberService.delete`만 회원을 잠그고 `PetService.register`는 `getById`(잠금 없음)를 쓰게 바꿔 보자. 등록↔탈퇴 테스트가 실패한다. PostgreSQL을 띄울 수 있다면 3절의 잠금 강도 표로 그 이유를 설명해 보자.
4. `LockTimeouts.DEFAULT_MILLIS`를 `"1000"`으로 바꾸고 네 번째 테스트를 돌려 보자. 어떤 검사가 실패하는가? 이 테스트가 "3초"라는 값을 어떻게 지키고 있는지 보자. 되돌리자.
5. 생각해 보기: 2차에서 "앨범(Album)에 여러 반려동물을 태그"하는 기능이 생긴다. 앨범 수정이 태그된 반려동물 행들을 잠가야 한다면, 2절의 표에 어떤 행이 추가되는가? 반려동물을 어떤 순서로 잠가야 하는가?
6. 생각해 보기: 409를 받은 앱은 무엇을 해야 할까? 바로 다시 보내기, 1초 뒤 다시 보내기, 사용자에게 알리기 중 무엇이 맞는가? 탈퇴와 습관 교체에서 답이 같은가?
