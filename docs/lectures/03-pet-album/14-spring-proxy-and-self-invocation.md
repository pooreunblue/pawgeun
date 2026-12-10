# 14. 스프링 프록시와 self-invocation: 붙여 놓은 어노테이션이 조용히 무시될 때

> 이 강의 한 줄 요약: **`@Transactional`, `@Async`, `@Cacheable` 같은 어노테이션은 스프링이 빈 앞에 세워 둔 "대리인(프록시)"이 가로채서 동작한다. 같은 클래스 안에서 `this.메서드()`로 부르면 대리인을 거치지 않으므로 어노테이션이 아무 일도 하지 않는다. 오류도 경고도 없다.**

이 강의는 PR #8의 2차 자동 리뷰(Gemini)가 짚은 항목(2-④)을 깊이 다룬다. 이 내용은 09강 함정 6번과 11강 함정 1번에서 한 단락씩 다뤘다. 여기서는 "왜 그런지"를 원리부터 보고, 직접 재현한 결과와 이 프로젝트의 어느 코드가 해당하는지를 정리한다.

## 1. 왜 필요한가

리뷰가 지적한 코드는 이것이다.

```java
// PetService.java
@Transactional
public void delete(Long memberId, Long petId) {
    Pet pet = getOwnedPetForUpdate(memberId, petId);   // ← 같은 클래스 안의 호출
    ...
}

@Transactional(propagation = Propagation.MANDATORY)
public Pet getOwnedPetForUpdate(Long memberId, Long petId) { ... }
```

`getOwnedPetForUpdate`에는 `MANDATORY`("진행 중인 트랜잭션이 없으면 예외")가 붙어 있다. 그런데 `delete`가 같은 클래스 안에서 그냥 부르면, 이 `MANDATORY` 검사는 **실행되지 않는다.** 지금은 `delete` 자체가 `@Transactional`이라 트랜잭션이 있어서 문제가 없다.

리뷰는 "리팩터링할 때 주의"를 당부했다. 이 프로젝트에서 그 "만약"이 실제로 어떻게 되는지는 4절에서 직접 확인했다. 결과를 미리 말하면, **이 프로젝트에서는 조용히 깨지지 않고 큰 소리로 실패한다.** 그 이유는 클래스에 붙은 `@Transactional(readOnly = true)` 덕분이고, 이 보호는 우연에 가깝다. 어노테이션 일반의 위험은 그대로이므로 원리를 아는 것이 중요하다.

## 2. 동작 원리: 대리인

### 비유: 회사의 안내 데스크

회사 사무실(빈)에 용건이 있는 방문객(다른 빈)은 **안내 데스크(프록시)**를 먼저 지난다. 데스크는 신분을 확인하고(트랜잭션 시작), 용건을 담당자에게 전하고, 끝나면 정리한다(커밋). 그런데 같은 사무실 안의 직원끼리는 데스크를 거치지 않고 서로 부른다. 직원 A가 "B씨, 이것 좀"이라고 부르는 것이다. 안내 데스크는 이 대화를 보지 못한다. 그래서 신분 확인도, 정리도 일어나지 않는다.

### 코드로 보면

스프링은 `@Transactional`이 붙은 클래스를 위해 **서브클래스(CGLIB 프록시)**를 만들어 빈으로 등록한다.

```text
다른 빈 ──호출──▶ [프록시 PetService$$Proxy]
                    │ ① 트랜잭션 처리 (시작/참여/MANDATORY 검사)
                    ▼
                  [진짜 PetService]
                    │ delete() 안에서 this.getOwnedPetForUpdate()
                    └──▶ 진짜 PetService의 메서드를 직접 호출 (프록시 안 거침)
```

주입받은 `petService`는 진짜 객체가 아니라 프록시다. 그래서 `PetTraitService`가 `petService.getOwnedPetForUpdate(...)`를 부르면 프록시를 거쳐 `MANDATORY` 검사가 실행된다. 하지만 `PetService` 안에서 `this.getOwnedPetForUpdate(...)`는 진짜 객체끼리의 직접 호출이다. 자바의 `this`는 진짜 객체를 가리키므로, 프록시가 끼어들 틈이 없다.

## 3. 직접 확인한 결과

작은 빈(`Probe`)을 만들어 두 경로를 비교했다.

```java
@Component
static class Probe {
    @Transactional(propagation = Propagation.MANDATORY)
    public String mandatory() { return "ran"; }

    public String callInternally() { return this.mandatory(); }   // @Transactional 없음
}
```

테스트 메서드에는 트랜잭션이 없는 상태에서 두 가지를 불렀다.

| 호출 | 결과 |
| --- | --- |
| `probe.mandatory()` (밖에서, 프록시 경유) | **`IllegalTransactionStateException`** (트랜잭션이 없다고 거부) |
| `probe.callInternally()` (안에서 `this.mandatory()`) | **`ran`** (검사 없이 그냥 실행됨) |

같은 메서드, 같은 상황(트랜잭션 없음)인데 부르는 경로에 따라 정반대의 결과가 나온다. H2와 PostgreSQL에서 모두 같았다(스프링 프록시의 동작이라 DB와 무관하다).

## 4. 이 프로젝트에서 해당하는 곳

| 호출하는 곳 | 같은 클래스? | 어노테이션이 적용되나 | 지금 문제가 되나 |
| --- | --- | --- | --- |
| `PetService.delete` → `getOwnedPetForUpdate` | 예 | **아니오** (`MANDATORY` 무시) | 아니오. `delete`가 `@Transactional`이라 트랜잭션이 이미 있다. 어노테이션을 지워도 클래스의 `readOnly` 덕에 큰 소리로 실패한다(아래) |
| `PetService.update` → `getOwnedPetForUpdate` | 예 | 아니오 | 아니오. 같은 이유(지워 보지는 않았다) |
| `PetService.getDetail` → `getOwnedPet` | 예 | 아니오 (`getOwnedPet`에는 어노테이션이 없고 클래스의 `readOnly`만) | 아니오 |
| `PetTraitService.replaceTraits` → `petService.getOwnedPetForUpdate` | **아니오** (다른 빈) | **예** (`MANDATORY` 검사) | 해당 없음. 의도대로 작동한다 |
| `PetTraitService.getTraits` → `petService.verifyOwnership` | 아니오 | 예 (클래스의 `readOnly`) | 해당 없음 |
| `MemberService.delete` → (예전) `getByIdForUpdate` | 예 | 아니오 (`MANDATORY` 무시) | 아니오. `delete`가 `@Transactional`이었다. 5회차 리뷰 뒤에는 `delete`가 `memberRepository.findByIdForUpdate`를 직접 불러서 이 자기 호출 자체가 없다. 검사가 있는 척하는 호출을 없앤 것이다 |
| `PetService.register` → `memberService.getByIdForUpdate` | **아니오** (다른 빈) | **예** (`MANDATORY` 검사) | 해당 없음. 의도대로 작동한다 |
| `MemberService.delete` → 이벤트 발행 → `PetService.onMemberDeleted` | 아니오 (이벤트 시스템이 프록시를 통해 호출) | 예 (`MANDATORY`) | 해당 없음. 이것이 `MANDATORY`가 가장 잘 일하는 자리다 |

즉 `MANDATORY`는 **다른 빈이 부를 때만** 검사한다. `delete`와 `update`에서의 내부 호출은 `@Transactional`이 바깥에서 이미 트랜잭션을 만들어 주는 덕에 안전하지만, 이 안전은 `delete`/`update`의 어노테이션에 기대고 있다.

### `delete`의 `@Transactional`을 지우면 실제로 어떻게 되나

리뷰가 걱정한 "리팩터링 실수"를 직접 해 봤다. `PetService.delete`의 `@Transactional`만 지우고 `PetApiTest`를 돌렸다(코드는 원복했다).

| DB | 결과 |
| --- | --- |
| PostgreSQL 17 | **2개 실패**: `반려동물을_삭제하면_습관_성격도_함께_지워진다`, `남의_반려동물은_조회_수정_삭제_모두_404로_존재를_숨긴다` |
| H2 | **1개 실패**: `반려동물을_삭제하면_습관_성격도_함께_지워진다` (H2에서 실패한 정확한 원인은 확인하지 않았다) |

PostgreSQL의 실패 메시지는 다음과 같았다.

```text
ERROR: cannot execute SELECT FOR NO KEY UPDATE in a read-only transaction
```

왜 이런 결과가 나왔는지 따라가 보자.

1. `PetService` 클래스에는 `@Transactional(readOnly = true)`가 붙어 있다(07강). 메서드에 어노테이션이 **없으면** 이 클래스 설정이 적용된다.
2. 그래서 `delete`는 "트랜잭션이 없는" 상태가 아니라 **읽기 전용 트랜잭션** 안에서 실행된다. `MANDATORY`는 어차피 내부 호출이라 검사되지 않았고, 설령 검사되었다 해도 읽기 전용 트랜잭션이 있으니 통과했을 것이다.
3. 읽기 전용 트랜잭션에서 `SELECT ... FOR NO KEY UPDATE`(잠금 조회)를 하면 PostgreSQL이 거부한다. 큰 소리로 실패한다.
4. 잠금 없이 실행되는 "조용한 실패"는 생기지 않았다.

이 보호는 **우연히 생긴 안전망**이다. 이 프로젝트의 서비스 클래스가 모두 `readOnly = true`를 기본으로 갖고 있고, 잠금 조회는 PostgreSQL에서 읽기 전용 트랜잭션을 거부하기 때문이다. 다음 경우에는 이 안전망이 없다.

- 클래스 수준 `@Transactional`이 없는 서비스에서 같은 실수를 하면 "트랜잭션이 아예 없는" 상태가 된다. 잠금이 얻자마자 풀리는 09강의 문제가 조용히 일어날 수 있다.
- `@Async`, `@Cacheable` 같은 다른 어노테이션은 이런 안전망이 없다(5절).

또 하나 알아 둘 것: `MANDATORY`는 **쓰기 가능한** 트랜잭션을 요구하지 않는다. 읽기 전용 트랜잭션도 "진행 중인 트랜잭션"이다. 예컨대 `PetTraitService.getTraits`(읽기 전용)가 실수로 `getOwnedPetForUpdate`를 부르면 `MANDATORY` 검사는 통과하고, PostgreSQL에서 위와 같은 오류가 난다.

그리고 이 사실은 테스트가 이 공백을 일부 지켜 준다는 뜻이다. 처음에는 "어느 테스트도 실패하지 않을 것"이라고 예상했는데 틀렸고, 직접 확인해서 바로잡았다. 다만 H2만으로는 이 오류 메시지를 볼 수 없다. PostgreSQL에서 전체 테스트를 한 번 돌려 보는 것이 중요한 이유다(12강 함정 5).

## 5. 같은 함정이 생기는 어노테이션들

프록시로 동작하는 모든 기능이 같은 한계를 가진다.

| 어노테이션 | 내부 호출 시 |
| --- | --- |
| `@Transactional` (모든 전파 속성) | 트랜잭션이 시작·참여·검사되지 않는다. `REQUIRES_NEW`로 새 트랜잭션을 기대했는데 **같은 트랜잭션에서 실행**된다 |
| `@Async` | 비동기가 아니라 **같은 스레드에서 동기**로 실행된다 |
| `@Cacheable`, `@CacheEvict` | 캐시를 거치지 않는다 |
| `@Retryable` | 재시도되지 않는다 |
| `@PreAuthorize` | 권한 검사가 실행되지 않는다 (**보안 구멍**) |

보안 어노테이션이 무시될 수 있다는 점이 가장 위험하다. 이 프로젝트는 `@PreAuthorize`를 쓰지 않고, 소유권 검사를 조회 조건(`id + memberId`, 02강)에 넣었다. 어노테이션이 아니라 **코드 안의 조건**이라 프록시와 무관하게 항상 실행된다. 02강에서 `@PreAuthorize` 방식을 "지금은 과하다"고 한 이유 중 하나다.

### 그 밖의 제약

- **`private`, `final`, `static` 메서드**에는 어노테이션이 적용되지 않는다. CGLIB 프록시는 서브클래스라서 이 메서드들을 가로챌 수 없다(스프링 6의 일부 설정에서는 `protected`/package-private도 적용되지만, `private`은 안 된다).
- **`final` 클래스**는 서브클래스를 만들 수 없어 프록시가 불가능하다. 자바 레코드는 `final`이라 `@Transactional`을 붙여도 소용이 없다.
- **`new`로 직접 만든 객체**는 스프링이 모르므로 프록시가 없다. `new PetService(...)`로 만든 객체의 `@Transactional`은 무시된다. 단위 테스트에서 이런 객체를 쓰면 트랜잭션 어노테이션을 검증할 수 없다(그래서 서비스의 트랜잭션 동작은 `@SpringBootTest`로 확인한다. 08강).

## 6. 해법

| 방법 | 동작 | 장점 | 단점 |
| --- | --- | --- | --- |
| **별도 빈으로 분리 (권장)** | 어노테이션이 필요한 메서드를 다른 클래스로 옮겨 주입받아 호출 | 가장 단순하고 명확. 프록시를 자연스럽게 거친다 | 클래스가 늘어난다 |
| 부르는 쪽 메서드에 같은 어노테이션 | `delete`에 `@Transactional`을 붙임 (현재) | 변경이 없다 | "붙어 있어서 안전"이라는 사실이 코드에 드러나지 않는다. 지우면 깨지지만, 이 프로젝트에서는 클래스의 `readOnly` 덕에 큰 소리로 실패한다(4절) |
| 자기 자신을 주입 (self-injection) | `@Lazy @Autowired PetService self;` 후 `self.method()` | 클래스를 안 나눈다 | 순환 참조 우회. 읽는 사람이 헷갈린다 |
| `AopContext.currentProxy()` | `((PetService) AopContext.currentProxy()).method()` | 설정만 켜면 됨(`exposeProxy = true`) | 스프링 API에 코드가 묶인다. 눈에 띄게 못생겼다 |
| `TransactionTemplate` 직접 사용 | 어노테이션 대신 코드로 트랜잭션 경계를 만든다 | 프록시와 무관하게 항상 동작 | 장황하다. 어노테이션의 간결함을 잃는다 |
| AspectJ 위빙 | 컴파일/로드 시점에 클래스 바이트코드에 직접 어드바이스를 심는다 | 내부 호출에도 적용된다 | 빌드 설정이 복잡해진다. 거의 쓰지 않는다 |

### 이 프로젝트는 왜 어느 것도 바꾸지 않았나

- 현재 안전하다(`delete`/`update`가 `@Transactional`).
- 별도 클래스로 분리하면 소유권 검사가 **한 클래스에 모여 있다**는 이점(02강: 가족 공유 때 한 곳만 고치면 된다)이 줄어든다.
- `getOwnedPetForUpdate`를 다른 서비스에서도 쓰므로 `MANDATORY`는 **그 경로에서는** 제 역할을 한다. 내부 호출 경로에서만 보호가 비어 있다.

대신 이 한계를 코드에 적어 두었다. 09강의 함정 6번과 11강의 함정 1번이다. 2차에서 이 서비스에 메서드가 많이 늘어나면 소유권 메서드를 `PetAccessService` 같은 별도 빈으로 분리하는 것을 검토한다.

## 7. 흔한 함정

1. **"붙였으니 적용되겠지"라고 믿기.** 가장 흔하고 가장 위험하다. 오류가 나지 않기 때문에 발견이 늦다.
2. **`REQUIRES_NEW`를 내부 호출에 쓰기.** 12강 4절의 "종마다 별도 트랜잭션" 해법이 정확히 이 함정이다. 같은 클래스 안에서 `REQUIRES_NEW` 메서드를 부르면 새 트랜잭션이 열리지 않아서, 실패한 하나가 바깥 트랜잭션 전체를 롤백 전용으로 만든다. 별도 빈이어야 한다.
3. **`@Async` 내부 호출을 비동기라고 믿기.** 사용자는 응답이 오래 걸리는 것으로 알게 된다.
4. **`private` 메서드에 `@Transactional`을 붙이기.** 컴파일러도 IDE도 경고하지 않는 경우가 많다.
5. **테스트에서 `new`로 서비스를 만들어 트랜잭션 동작을 확인하려 하기.** 프록시가 없으니 어노테이션이 모두 무시된다. 통합 테스트(`@SpringBootTest`)로 확인한다.
6. **프록시 객체의 클래스 비교.** `petService.getClass()`는 `PetService`가 아니라 `PetService$$SpringCGLIB$$0` 같은 서브클래스다. `getClass() == PetService.class` 비교는 실패한다. `AopUtils.getTargetClass(petService)`를 쓴다.

## 8. 대안과 비교: 보호를 어디에 두나

| 방법 | 적용 범위 | 우회 가능성 |
| --- | --- | --- |
| 어노테이션 (`@Transactional(MANDATORY)`) | 프록시를 거치는 호출 | 내부 호출로 우회된다 |
| 코드로 검사 (`TransactionSynchronizationManager.isActualTransactionActive()` 확인 후 예외) | 모든 호출 | 우회 불가. 다만 코드가 길어진다 |
| 테스트로 지킴 | 테스트가 호출하는 경로 | 테스트가 없는 경로는 비어 있다 |
| ArchUnit 같은 구조 검사 | "`@Transactional(MANDATORY)` 메서드는 같은 클래스에서 호출하지 않는다" | 라이브러리와 규칙이 필요하다 |

규칙을 어노테이션에 맡기면 간결하지만, 그 어노테이션이 **적용되는 경로**를 알고 써야 한다. 반대로 02강의 소유권 검사처럼 **코드 안의 조건**으로 두면 경로와 상관없이 항상 지켜진다. 이 프로젝트는 보안에 가까운 규칙(소유권)은 코드로, 인프라성 규칙(트랜잭션)은 어노테이션으로 나눠 두었다.

## 직접 해 보기

1. 간단한 `@Component` 빈을 임시로 만들어, `@Transactional(propagation = MANDATORY)` 메서드 하나와 그것을 `this.`로 부르는 메서드 하나를 만들자. 테스트에서 둘을 각각 부르면 결과가 어떻게 다른가? (이 강의 3절과 같은 실험이다. 빈은 `@Import`로 등록해야 한다. 중첩 클래스는 컴포넌트 스캔에서 빠진다.)
2. `PetService.delete`의 `@Transactional`을 잠깐 지우고 `PetApiTest`를 H2로 돌려 보자. 1개가 실패한다. 어떤 테스트인가? 그 테스트가 무엇을 확인해서 잡았는가? 되돌리자. (PostgreSQL을 띄울 수 있다면 12강 직접 해 보기 4번처럼 같은 테스트를 PostgreSQL로 돌려 보자. 실패하는 테스트가 2개로 늘고, 메시지가 달라진다.)
3. 임시 빈에서 `this.mandatory()` 대신 `@Autowired Probe self`(`@Lazy`)로 자신을 주입받아 `self.mandatory()`를 부르면 결과가 달라지는가?
4. `petService.getClass().getName()`을 출력해 보자. 클래스 이름에 `$$SpringCGLIB$$`가 보이는가? 이것이 프록시라는 증거다.
5. 생각해 보기: 12강의 `SpeciesInitializer`를 "종마다 별도 트랜잭션"으로 고친다면, 종 하나를 저장하는 메서드를 어디에 두어야 `REQUIRES_NEW`가 동작하는가?
