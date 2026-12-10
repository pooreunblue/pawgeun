# 12. 확인하고 행동하기(Check-Then-Act)와 DB 제약: 등록↔탈퇴, 종 초기화

> 이 강의 한 줄 요약: **"있는지 확인하고, 없으면 넣는다"는 코드는 확인과 실행 사이의 틈에서 깨진다. 이 틈은 애플리케이션 코드로 완전히 막을 수 없다. 최종 방어선은 DB 제약(UNIQUE, 외래키)이고, 애플리케이션이 할 일은 제약이 거절했을 때 올바른 응답으로 바꾸는 것이다. 그리고 그 예외를 "잡고 계속하는" 것은 트랜잭션 안에서는 통하지 않는다.**

이 강의는 PR #8의 2차 자동 리뷰(Gemini)가 지적했지만 **코드로는 고치지 않은** 두 항목을 깊이 다룬다. 고치지 않은 이유를 이해하려면, 문제가 정확히 어떻게 일어나고 어떤 해법이 있는지 알아야 한다. 이 강의의 모든 "확인했다"는 H2와 PostgreSQL 17에서 실제로 돌려 본 결과다. 둘이 다르면 따로 적었다.

- 리뷰 2-①: `PetService.register`와 `MemberService.delete`가 겹치면 500이 난다
- 리뷰 2-②: 서버가 여러 대 뜰 때 `SpeciesInitializer`가 충돌한다

## 1. 왜 필요한가: 확인과 실행 사이의 틈

### 패턴의 모양

```java
if (!repository.exists(x)) {      // 확인 (Check)
    repository.save(x);           // 실행 (Act)
}
```

이 프로젝트에 이 모양이 세 군데 있다.

| 위치 | 확인 | 실행 | 틈에서 깨지는 경우 |
| --- | --- | --- | --- |
| `MemberService.signUp` (2단계) | 이메일이 이미 있나 | 회원 INSERT | 같은 이메일로 동시 가입 |
| `PetService.register` | `memberService.getById`로 회원이 있나 | 반려동물 INSERT | 확인 직후 회원이 탈퇴 |
| `SpeciesInitializer.run` | `existsByCode`로 종이 있나 | 종 INSERT | 서버 두 대가 동시에 기동 |

### 비유: 식당 예약

전화로 "토요일 7시 자리 있나요?" 하고 물으면 직원이 "있습니다"라고 답한다. 당신이 "그럼 예약할게요"라고 말하기 전에 다른 손님이 같은 자리를 예약했다. 질문(확인)과 예약(실행)이 **하나의 동작이 아니라 두 동작**이라서 생기는 일이다. 해결책은 질문을 잘하는 것이 아니다. 예약 장부(DB 제약)가 "그 자리는 이미 찼습니다"라고 **마지막에 거절**해 주는 것이다.

### 왜 트랜잭션이 이것을 막아 주지 않나

두 요청이 각자 트랜잭션 안에 있어도 마찬가지다. PostgreSQL의 기본 격리 수준 READ COMMITTED에서는 다른 트랜잭션이 아직 커밋하지 않은 변경이 보이지 않는다(09강). 확인 시점에 "없다"가 맞았어도, 실행 시점에는 다른 트랜잭션이 커밋해서 틀려 있을 수 있다. 격리 수준을 올리면(SERIALIZABLE) DB가 막아 주기도 하지만, 그 대가와 재시도 부담은 09강 대안 표에서 봤다.

## 2. 등록 ↔ 탈퇴 경쟁 (리뷰 2-①)

### 무엇이 일어나나: 순서가 두 가지다

리뷰는 한 가지 순서만 말했다. 실제로 확인해 보니 순서에 따라 **결과가 반대**가 된다. 같은 회원의 `register`(B)와 `delete`(A)가 겹치는 경우다.

**순서 1 (리뷰가 말한 것): 확인 → 탈퇴 완료 → INSERT**

```text
B(등록): 회원이 있는지 확인 ✓
A(탈퇴): 반려동물 삭제 → 회원 삭제 → 커밋
B(등록): 반려동물 INSERT → 외래키 위반 → DataIntegrityViolationException → 500
결과: 회원 0명, 반려동물 0마리 (A 성공, B 실패)
```

**순서 2 (리뷰가 놓친 것): 탈퇴가 시작되고 → 등록이 끝나고 → 탈퇴 커밋**

```text
A(탈퇴): 리스너가 "이 회원의 반려동물 모두 삭제" 실행 (아직 반려동물 없음) ... 커밋 대기
B(등록): 회원 확인 ✓ → 반려동물 INSERT → 커밋 (성공)
A(탈퇴): 커밋하며 회원 DELETE → 반려동물이 이 회원을 가리킴 → 외래키 위반 → 500
결과: 회원 1명, 반려동물 1마리 (A 실패, B 성공)
```

실제로 돌려 본 결과다(H2와 PostgreSQL에서 같았다).

```text
순서 1: A(탈퇴)=성공 / B(등록)=실패(DataIntegrityViolationException) / 남은 회원=0, 반려동물=0
순서 2: A(탈퇴)=실패(DataIntegrityViolationException) / B(등록)=성공 / 남은 회원=1, 반려동물=1
```

### 순서 2가 더 불편한 이유

순서 1은 "이미 탈퇴한 회원이 등록을 시도했다"라서 실패해도 자연스럽다. 순서 2는 **탈퇴 요청이 500으로 실패한다.** 이 서비스는 "떠날 때 데이터를 모두 지운다"는 약속(설계 원칙의 "삭제 가능성")이 핵심이라, 탈퇴가 실패하는 쪽이 더 무겁다. 다시 시도하면 성공할 것이다(이번에는 리스너가 방금 생긴 반려동물도 지운다. 이 재시도는 직접 확인하지 않고 논리로 판단했다). 어쨌든 사용자는 500을 본다.

### 그래도 데이터는 깨지지 않는다

두 순서 모두에서 **외래키가 최종적으로 일관성을 지켰다.** "주인 없는 반려동물"도, "반려동물이 남은 채 지워진 회원"도 생기지 않았다. 문제는 응답 코드뿐이다. 이것이 "DB 제약이 최종 방어선"이라는 말의 뜻이다. 제약이 없었다면 순서 1에서 주인 없는 반려동물이 그대로 저장되었을 것이다.

### 왜 순서 2가 생기나: JPA의 지연된 DELETE

순서 2는 JPA 때문에 생긴다. `memberRepository.delete(member)`는 SQL을 바로 보내지 않고 **커밋 직전 flush 때** 보낸다(05강, 07강). 반면 리스너의 일괄 삭제(`@Modifying` 쿼리)는 즉시 실행된다. 그래서 탈퇴 트랜잭션은 "반려동물을 이미 지웠지만 회원 DELETE는 아직 DB에 가지 않은" 상태로 한동안 머문다. 이 구간에 등록이 끼어들면 등록은 막히지 않고 성공한다(회원 행이 아직 멀쩡하므로). 그러고 나서 탈퇴가 회원 DELETE를 보낼 때 새 반려동물이 걸린다.

실제로 이 실험에서도 등록(B)은 기다리지 않고 바로 끝났다. H2와 PostgreSQL 모두 같았다.

### SQL로 직접 보면: PostgreSQL의 대기

회원 DELETE가 **이미 DB에 도착한 뒤**라면 PostgreSQL은 다르게 반응한다. 외래키 검사가 부모 행에 잠금(`FOR KEY SHARE`)을 걸기 때문에, 부모가 지워지는 중이면 INSERT가 **기다렸다가** 실패한다. psql 두 개로 재현했다(애플리케이션을 거치지 않은 순수 SQL이다).

```text
A: begin; delete from member where id=1; (3초 유지) commit
B(1초 뒤): insert into pet(member_id, ...) values (1, ...)
→ B는 2.1초 기다린 뒤:
  ERROR: insert or update on table "pet" violates foreign key constraint "pet_member_id_fkey"
  DETAIL: Key (member_id)=(1) is not present in table "member".
```

이것이 순서 1을 DB 쪽에서 본 모습이다. 이 SQL 실험은 H2에서 해 보지 않았다. DB마다 대기 방식은 다를 수 있지만, 두 순서 모두 **최종 결과(외래키 위반으로 한쪽이 실패, 데이터는 일관)**가 같다는 것은 두 DB에서 앱 수준으로 확인했다.

### 해법 후보

| 방법 | 순서 1 | 순서 2 | 비용 |
| --- | --- | --- | --- |
| 아무것도 안 함 (현재) | 500 | 500 (탈퇴 실패) | 없음 |
| `register`가 `DataIntegrityViolationException`을 `MEMBER_NOT_FOUND`로 변환 | 해결(404/401) | 그대로 | 코드 몇 줄. `signUp`과 같은 방식(3절) |
| 전역 처리기가 `DataIntegrityViolationException`을 409로 변환 | 409 | 409 | 한 곳에서 처리. 다만 어떤 제약인지 구분하지 못해 모든 위반이 409가 된다 |
| 회원 행을 잠금: `delete`는 `FOR UPDATE`, `register`는 `FOR SHARE` | 해결 | 해결 | 09강과 같은 패턴. 두 경로 모두 고쳐야 하고, 순서 2는 `delete`가 잠금을 **리스너보다 먼저** 얻어야 한다 |
| 탈퇴를 클라이언트가 재시도 | - | 해결 | 서버 코드 변경 없음. 사용자에게 500이 보인다 |

잠금 방식을 순서 2에 쓰려면 이유가 있다. `delete`가 "회원 `FOR UPDATE` → 리스너로 반려동물 삭제 → 회원 삭제" 순서로 일하고, `register`가 "회원 `FOR SHARE` → INSERT"로 일하면, 둘은 회원 행에서 만나 한 줄로 선다. 탈퇴가 먼저면 등록은 회원을 찾지 못해 실패하고(순서 1과 같은 결과를 깔끔한 코드로), 등록이 먼저면 탈퇴가 기다렸다가 리스너가 방금 생긴 반려동물까지 지운다. 이 설계는 논리로 세웠을 뿐 **직접 구현해서 검증하지 않았다.**

### 왜 그때 고치지 않았나 (그리고 고친 지금)

> **이후 고쳤다.** 세 번째 리뷰(1-①)가 같은 경쟁과 함께 탈퇴↔반려동물 삭제의 데드락을 지적했다. 회원 행 잠금 하나로 둘을 함께 풀 수 있어서, 위 표의 "회원 행을 잠금" 방식을 구현했다. 탈퇴와 등록이 모두 `MemberService.getByIdForUpdate`로 회원 행을 잠근다. 위 설계에서는 등록을 `FOR SHARE`로 잠근다고 적었지만, 실제로는 두 경로가 같은 `PESSIMISTIC_WRITE`(PostgreSQL에서 `FOR NO KEY UPDATE`)를 쓴다. 이제 두 순서 모두 500이 나지 않는다. 탈퇴가 먼저면 등록이 404, 등록이 먼저면 탈퇴가 기다렸다가 새 반려동물까지 지운다. 두 순서 모두 테스트(`MemberWithdrawalConcurrencyTest`)로 확인했다. 자세한 내용은 15강에 있다. 아래는 그때 보류한 이유이고, 판단 과정을 남기려고 지우지 않았다.

- 같은 사람이 **등록과 탈퇴를 거의 동시에** 눌러야 한다. 한 계정의 두 요청이다.
- 데이터는 깨지지 않는다(외래키).
- 가장 무거운 쪽(순서 2의 탈퇴 실패)도 재시도하면 성공할 것이다(논리 판단).
- 잠금 방식은 회원 모듈과 반려동물 모듈 양쪽을 건드린다. 모듈을 이벤트로 떼어 놓은 구조(05강)에서 회원 모듈이 "반려동물이 등록 중일 수 있다"는 사정을 알게 되는 셈이라 비용이 크다.
- 변환 방식(`DataIntegrityViolationException` → 비즈니스 예외)은 저렴하지만 순서 2는 못 고친다.

2차에서 사진·앨범이 늘어 "등록 중 탈퇴" 경로가 많아지면, 전역 처리기로 한 번에 변환하는 방식(409)을 먼저 검토하는 것이 좋다. 의사결정 기록의 "추후 재검토"에 적어 두었다.

## 3. 모범 답안이 이미 있다: `MemberService.signUp`

2단계에서 같은 문제를 이미 풀었다.

```java
// MemberService.java
@Transactional
public Member signUp(String email, String rawPassword, String nickname) {
    String normalized = normalizeEmail(email);
    if (memberRepository.existsByEmail(normalized)) {          // ① 확인: 빠른 거절 (친절한 메시지)
        throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
    }
    Member member = ...;
    try {
        // saveAndFlush: 즉시 DB에 반영해야 유니크 제약 위반을 여기서 잡을 수 있다.
        return memberRepository.saveAndFlush(member);           // ② 실행 + 즉시 flush
    } catch (DataIntegrityViolationException e) {
        // 동시 가입으로 existsByEmail 검사를 둘 다 통과한 경우
        throw new BusinessException(ErrorCode.EMAIL_DUPLICATED); // ③ 제약 위반을 올바른 응답으로 변환
    }
}
```

세 부분의 역할이 다르다.

- **① 확인**은 최종 방어선이 아니다. 대부분의 요청(순차 요청)을 **빨리, 친절하게** 거절하는 용도다.
- **`email` 칸의 `unique` 제약**이 최종 방어선이다. 엔티티에 선언되어 있어 어떤 경로든 중복을 막는다.
- **② `saveAndFlush`**: 그냥 `save`는 SQL을 커밋 때까지 미룰 수 있다(07강). 그러면 예외가 `catch` 밖, 커밋 시점에 터진다. 즉시 flush해야 예외가 이 `try` 안에서 난다. (`IDENTITY` 전략은 `save`도 즉시 INSERT지만(13강), 그것에 기대지 않고 의도를 코드로 드러냈다.)
- **③ 변환**: DB 예외를 사용자가 이해하는 응답(409 `EMAIL_DUPLICATED`)으로 바꾼다.

### 잡고 "계속"하지 않고 잡고 "다시 던진다"

③이 안전한 이유가 있다. 예외를 잡았지만 **다른 예외를 던진다.** 그러면 트랜잭션은 어차피 롤백되므로, 롤백 표시가 된 트랜잭션을 더 쓸 일이 없다. 4절에서 보듯 "잡고 같은 트랜잭션에서 계속 일하기"는 다른 문제다.

`PetService.register`에 같은 방식을 쓴다면 이런 모양이 된다(적용하지 않았다).

```java
try {
    return PetResponse.from(petRepository.saveAndFlush(pet));
} catch (DataIntegrityViolationException e) {
    throw new BusinessException(ErrorCode.MEMBER_NOT_FOUND);   // 순서 1을 500에서 4xx로
}
```

단, `DataIntegrityViolationException`은 외래키뿐 아니라 NOT NULL, 길이 초과, 유니크 등 **모든** 무결성 위반을 뜻한다. 어느 제약인지 확인하지 않고 전부 `MEMBER_NOT_FOUND`로 바꾸면, 나중에 생긴 다른 버그를 "회원 없음"으로 잘못 설명하게 된다. 제약 이름(`pet_member_id_fkey` 등)을 확인하거나, 예외의 원인(`ConstraintViolationException.getConstraintName()`)으로 구분해야 한다.

## 4. 종 초기화 경쟁 (리뷰 2-②)

### 무엇이 일어나나

```java
// SpeciesInitializer.run (@Transactional)
if (!speciesRepository.existsByCode(species.code())) {     // 확인
    speciesRepository.save(new Species(...));              // 실행
}
```

서버 A와 B가 동시에 기동하는 경우를 순서로 만들어 재현했다.

```text
A: existsByCode("DOG") → false          (A는 여기서 멈춤)
B: existsByCode("DOG") → false → INSERT → 커밋
A: INSERT → UNIQUE 위반 (species.code)  → DataIntegrityViolationException
```

`species.code`는 `unique = true`라서 DB가 중복을 막았다. 데이터는 깨지지 않는다. 다만 A는 **기동 중에 예외**가 나서 서버가 뜨지 않을 수 있다. 서버가 한 대일 때는 일어나지 않고, 무중단 배포나 오토스케일링에서 두 대가 동시에 뜰 때 생긴다.

### 리뷰의 제안 "예외를 잡아서 무시"가 통하는가

리뷰는 "`DataIntegrityViolationException`을 catch하여 무시"를 권했다. 같은 트랜잭션 안에서 그렇게 하면 **통하지 않는다.** 두 가지 이유를 각각 확인했다.

**① Spring이 트랜잭션에 "롤백 전용" 표시를 한다 (H2에서 확인)**

```java
transaction.executeWithoutResult(s -> {
    try { speciesRepository.save(new Species("DOG", "중복")); }          // 유니크 위반
    catch (DataIntegrityViolationException e) { /* 무시하고 계속 */ }
});
// → UnexpectedRollbackException:
//   Transaction silently rolled back because it has been marked as rollback-only
```

이 동작은 DB가 아니라 Spring의 트랜잭션 관리가 하는 일이라 DB와 무관할 것이다. 다만 PostgreSQL에서는 이 실험을 돌려 보지 않았다.

`speciesRepository.save`는 그 자체가 `@Transactional`인 메서드(`SimpleJpaRepository`)다. 예외가 그 메서드를 빠져나가는 순간, Spring의 트랜잭션 인터셉터가 **바깥 트랜잭션에 롤백 전용 표시**를 한다. 이후 `catch`로 예외를 삼켜도 표시는 지워지지 않아서, 커밋 때 `UnexpectedRollbackException`이 난다. 서버는 결국 뜨지 못한다.

**② PostgreSQL은 에러 난 트랜잭션을 아예 못 쓴다**

SQL로 직접 확인했다.

```text
begin;
insert into species(code) values ('DOG');     -- 이미 있음
ERROR:  duplicate key value violates unique constraint "species_code_key"
insert into species(code) values ('FISH');
ERROR:  current transaction is aborted, commands ignored until end of transaction block
commit;     -- 실제로는 롤백된다
select count(*) from species where code='FISH';   -- 0
```

PostgreSQL은 문장 하나가 실패하면 그 트랜잭션 전체를 "중단됨" 상태로 만든다. 이후 어떤 문장도 실행되지 않는다. 그래서 `catch`로 자바 예외를 삼켜도 DB 쪽 트랜잭션은 이미 못 쓰게 되었다. (H2에서 같은 SQL을 돌려 보지는 않았다. ①은 H2와 PostgreSQL 양쪽의 앱 수준 실험에서 확인했지만, ②는 PostgreSQL의 SQL 수준에서만 확인한 것이다. DB마다 이 동작이 다를 수 있다는 점은 아래 함정 5번에서 다시 다룬다.)

### 통하는 해법

| 방법 | 동작 | PostgreSQL 확인 | 비고 |
| --- | --- | --- | --- |
| `INSERT ... ON CONFLICT (code) DO NOTHING` | 충돌하면 조용히 건너뜀. 에러가 아니므로 트랜잭션이 중단되지 않는다 | **확인함**: `DOG`는 건너뛰고 `FISH`는 저장되었다 | 네이티브 쿼리가 필요하다. 테스트 DB(H2)가 이 문법을 지원하는지는 **확인하지 않았다** |
| 종마다 별도 트랜잭션(`REQUIRES_NEW`) | 실패한 트랜잭션만 롤백되고 다음 종은 새 트랜잭션에서 진행 | 확인하지 않음(논리) | 호출은 같은 클래스 안이면 프록시를 못 거친다(14강). 별도 빈으로 분리해야 한다 |
| 트랜잭션 없이 종마다 `save`(각각 자기 트랜잭션) 후 바깥에서 `catch` | 실패한 `save`의 트랜잭션은 이미 끝났고, 바깥에는 영향이 없다 | 확인하지 않음(논리) | `run`의 `@Transactional`을 없애야 한다 |
| 세이브포인트(`SAVEPOINT`) | 실패한 문장만 되돌리고 같은 트랜잭션을 계속 쓴다 | **확인함**: `rollback to savepoint` 후 `BIRD`가 저장되었다 | JPA에서 직접 다루기 어렵다. JDBC 수준에서 쓴다 |
| 어드바이저리 락(`pg_advisory_xact_lock`) | 초기화 구간을 한 번에 하나의 서버만 실행 | 확인하지 않음 | PostgreSQL 전용 |
| **Flyway 마이그레이션으로 이관** | 스키마 변경과 기준 데이터를 배포 도구가 한 번만 실행(자체 잠금) | - | 이 프로젝트가 이미 계획한 방향이다. 서버가 여러 대가 되기 전에 함께 처리한다 |

### 왜 지금 고치지 않았나

서버가 한 대다. 코드 주석(`SpeciesInitializer`)과 1차 기록에 "Flyway를 도입하면 마이그레이션 스크립트로 옮긴다"고 이미 적혀 있다. 지금 `ON CONFLICT`로 고치면 테스트 DB(H2)에서 같은 쿼리가 도는지부터 확인해야 하고, 어차피 Flyway 때 버릴 코드가 된다. **서버를 두 대 이상으로 늘리는 시점이 이 문제를 처리할 시점**이다.

## 5. 흔한 함정

1. **확인을 최종 방어선으로 믿기.** `exists` 확인은 빠른 거절이지 보증이 아니다. 최종 방어선은 DB 제약이다. 제약이 없으면(예: `unique`를 빠뜨린 칸) 이 경쟁은 **조용히 중복 데이터가 된다.** 이 프로젝트에서 `unique`가 있는 칸은 `member.email`, `species.code`다. 유니크 제약을 걸 수 없는 규칙(예: "회원당 반려동물 N마리 이하")은 잠금으로 풀어야 한다(09강).
2. **예외를 삼키고 같은 트랜잭션에서 계속하기.** 4절의 두 가지 이유로 통하지 않는다. 잡았으면 **다시 던지거나**(`signUp` 방식), 트랜잭션을 분리하거나, 예외가 나지 않는 쿼리(`ON CONFLICT`)를 쓴다.
3. **`save`만 믿고 `try`로 감싸기.** `save`는 flush를 미룰 수 있어서 예외가 `try` 밖(커밋 시점)에서 난다. `saveAndFlush`로 즉시 반영하거나, `IDENTITY`처럼 즉시 INSERT되는 전략임을 알고 써야 한다(13강).
4. **모든 `DataIntegrityViolationException`을 한 가지로 해석하기.** 외래키, 유니크, NOT NULL, 길이 초과가 모두 이 예외다. 어느 제약인지 구분하지 않으면 엉뚱한 설명을 응답에 싣는다.
5. **테스트 DB와 운영 DB의 동작 차이를 모르기.** 4절의 ②(에러 난 트랜잭션을 못 쓰는 것)는 PostgreSQL의 동작이다. 같은 코드가 H2에서는 통과하고 PostgreSQL에서만 실패할 수 있다. 중요한 동시성·예외 동작은 운영과 같은 DB에서도 한 번 돌려 본다. 이 프로젝트의 전체 테스트(62개)는 PostgreSQL 17에서도 통과하는 것을 확인했다. 임시 컨테이너를 띄우고 `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` 환경 변수를 주어 같은 테스트를 실행했다. 환경 변수만 바뀐 재실행은 Gradle이 "변경 없음"으로 건너뛰므로 `--rerun-tasks`가 필요하다.
6. **오류 메시지에 DB 내부를 그대로 싣기.** 위반 메시지에는 테이블명, 제약 이름, 값이 들어 있다. 사용자 응답에는 비즈니스 의미로 바꾼 메시지만 싣는다(2단계 07강).

## 6. 대안과 비교: 어디서 막을 것인가

| 막는 곳 | 예 | 장점 | 단점 |
| --- | --- | --- | --- |
| DB 제약 | `UNIQUE`, 외래키 | 어떤 경로로도 우회 불가. 가장 확실 | 위반이 예외로 오므로 응답 변환이 필요 |
| 잠금 (비관적) | `SELECT FOR UPDATE` (09강) | 충돌 자체를 줄 세워 예외 없이 처리 | 잠금 대기, 모든 경로가 같은 잠금을 써야 함 |
| 낙관적 락 (`@Version`) | 버전 비교 | 잠금 없음 | 충돌 시 재시도 필요 |
| 원자적 SQL | `ON CONFLICT DO NOTHING`, `UPDATE ... WHERE` 조건 | 확인과 실행이 한 문장이라 틈이 없음 | 네이티브 SQL, DB 종속 |
| 애플리케이션 확인만 | `if (!exists) save` | 간단 | **틈이 남는다.** 단독으로는 불충분 |
| 멱등 키 | 같은 요청 ID는 한 번만 | 재시도·중복 클릭에 강함 | 내용이 다른 두 요청은 못 막음 |

실무에서는 보통 **DB 제약(최종) + 빠른 확인(친절) + 예외 변환(응답)**의 세 겹을 쓴다. `signUp`이 정확히 그 모양이다.

## 직접 해 보기

1. `MemberService.signUp`의 `catch` 블록을 지우고, 같은 이메일로 가입을 동시에 보내는 테스트를 상상해 보자. 두 번째 요청은 어떤 응답을 받는가? (힌트: `existsByEmail` 확인은 둘 다 통과한다.) `unique` 제약이 없었다면 어떻게 되는가?
2. 등록↔탈퇴의 순서 1을 재현해 보자. `PetServiceTest`를 하나 만들어, 바깥 트랜잭션에서 `memberRepository.findById(id)`로 "확인"을 흉내 낸 뒤, 다른 스레드에서 `memberService.delete(id)`를 끝내고, 돌아와 `petService.register(...)`를 부르면 어떤 예외가 나는가? (08강의 latch 방식과 `PetUpdateConcurrencyTest`를 참고하자.)
3. 2번의 두 순서를 모두 만들어 보고, 순서 2에서 **탈퇴가** 실패하는 것을 확인하자. 남은 회원과 반려동물은 몇 명, 몇 마리인가?
4. `docker`로 PostgreSQL을 하나 띄우고(`docker run -d --rm -e POSTGRES_PASSWORD=x -p 127.0.0.1::5432 pgvector/pgvector:pg17`), `begin;`으로 시작해 유니크 위반을 일부러 내고 다음 문장을 실행해 보자. `current transaction is aborted` 메시지를 직접 보자. `savepoint`를 쓰면 어떻게 달라지는가?
5. 생각해 보기: `SpeciesInitializer`를 `INSERT ... ON CONFLICT DO NOTHING` 하나로 바꾸면 "확인"이 사라진다. 이 경우에도 `species.code`의 `unique` 제약은 필요한가? (힌트: `ON CONFLICT (code)`가 무엇을 기준으로 충돌을 판단하는지 생각해 보자.)
6. 생각해 보기: "회원당 반려동물은 최대 10마리"라는 규칙을 추가한다. 유니크 제약으로 막을 수 있는가? 확인(`count`)과 실행(`save`) 사이의 틈을 어떻게 막겠는가? 09강의 어떤 방법이 맞는가?
