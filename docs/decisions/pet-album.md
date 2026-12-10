# 반려동물·앨범 의사결정 기록

상태: 1차 확정 (2026-11-26) · 1차 리뷰 반영 확정 (2026-12-09) · 1차 리뷰 반영 2회차 확정 (2026-12-09) · 3회차 확정 (2026-12-09) · 4회차 확정 (2026-12-09) · 5회차 확정 (2026-12-10) · 6회차 확정(반영 없음, 2026-12-10) · 7회차 확정 (2026-12-10) · 8회차 확정 (2026-12-10) · 2차 미작성

3단계(F1 추억 앨범, F9 습관·성격, F13 타임라인)를 PR 두 개로 나눈다.

- 1차: 종, 반려동물, 습관·성격 (이 문서의 1차)
- 2차: 사진 업로드, 앨범, 타임라인 (1차 머지 후 작성)

API와 테이블은 [API 목록](../design/api.md) 3단계, [ERD](../design/erd.md)를 따른다.

## 1차 (PR #8)

### 문제 / 배경

2단계까지는 "누가 로그인했는가"만 알았다. 3단계부터 회원이 소유한 데이터(반려동물)가 생긴다. 그래서 다음 문제를 처음으로 풀어야 한다.

- 남의 반려동물을 id만 바꿔서 조회·수정·삭제하지 못하게 막는 방법
- 서버가 처음부터 가지고 있어야 하는 기준 데이터(종 목록)를 넣는 방법
- 부분 수정(PATCH)에서 "안 보냄"과 "지움"을 구분하는 방법 (이별 날짜를 잘못 입력했다가 취소하는 경우)
- 회원 탈퇴 시 반려동물과 기록까지 모두 지우는 방법 (설계 원칙 "삭제 가능성")

### 검토한 대안

| 주제 | 대안 | 비고 |
| --- | --- | --- |
| 소유권 검사 | 조회 후 회원 id 비교, 다르면 403 | 403 응답이 "그 id의 반려동물이 존재한다"는 사실을 알려 준다 |
|  | `findByIdAndMemberId`로 조회, 없으면 404 (선택) | 남의 것과 없는 것을 구분할 수 없게 숨긴다 |
|  | Spring Security `@PreAuthorize` + 권한 평가기 | 지금 규모에 개념 부담이 크다 |
| 종 초기 데이터 | `data.sql` | 매 기동마다 실행되어 중복 방지 SQL이 필요하다. PostgreSQL과 H2의 문법 차이 위험 |
|  | 기동 시 Java 초기화기(`ApplicationRunner`)가 없는 코드만 추가 (선택) | DB 종류와 무관하고, 여러 번 실행해도 결과가 같다 |
|  | Flyway 도입 | 정석이지만 `ddl-auto=update` 전체를 바꾸는 별도 작업이다 |
|  | 종을 enum으로만 두고 테이블 없음 | ERD의 WORLD가 종을 참조하고, 종 추가를 데이터로 하려는 원칙과 맞지 않는다 |
| PATCH의 "지움" 표현 | null이면 변경 없음, 지움은 불가 | 이별 날짜를 잘못 넣으면 되돌릴 수 없다 |
|  | `Optional` 필드로 "안 보냄/null"을 구분 | Jackson의 부재·null 처리 규칙에 기대야 해서 동작이 눈에 잘 안 보인다 |
|  | null이면 변경 없음 + 지움 전용 플래그 `clearPassedDate` (선택) | 요청만 보고 의도가 명확하다 |
| 상태(`status`) 관리 | 클라이언트가 `status`를 직접 보냄 | 이별 날짜와 상태가 어긋날 수 있다 |
|  | 저장하지 않고 이별 날짜로 계산 | 6단계 스케줄러가 상태로 조회할 때 불리하다 |
|  | 저장하되 이별 날짜가 바뀔 때 엔티티가 함께 바꿈 (선택) | 조회하기 쉽고, 어긋날 경로가 없다 |
| 습관·성격 전체 교체 | `Pet`이 컬렉션을 가지고 `orphanRemoval` | 양방향 연관관계가 생기고, 목록을 비울 때 행마다 DELETE가 나간다 |
|  | 기존 행을 일괄 삭제(`@Modifying` 쿼리)한 뒤 새로 저장 (선택) | 단방향 유지, 쿼리가 예측 가능하다 |
| 탈퇴 시 연쇄 삭제 | DB 외래키 `ON DELETE CASCADE` | 2차의 사진 파일은 DB 밖에 있어서 지워지지 않는다 |
|  | `MemberService`가 `PetService`를 직접 호출 | 이후 앨범, 아바타, 메시지까지 회원 모듈이 모두 알아야 한다 |
|  | 탈퇴 이벤트를 발행하고 각 모듈이 듣고 지움 (선택) | 회원 모듈은 다른 모듈을 모른다. 같은 트랜잭션에서 동기로 처리한다 |

### 선택한 방법과 이유

- **소유권**: 모든 반려동물 접근은 `PetService.getOwnedPet(memberId, petId)` 한 곳을 거친다. 남의 것이든 없는 것이든 `PET_NOT_FOUND`(404)로 같게 응답한다. 2단계에서 로그인 실패 메시지를 통일한 것과 같은 이유(존재 여부 숨기기)다.
- **종**: `Species` 엔티티(`code` 유니크, `name`)를 두고, 기동 시 `SpeciesInitializer`가 `DOG/강아지`가 없으면 넣는다. 첫 월드는 강아지 하나라는 설계(overview 5절)를 따른다. 반려동물 등록 요청은 종을 id가 아니라 `speciesCode`(`"DOG"`)로 받는다. DB id는 환경마다 다를 수 있지만 코드는 고정이기 때문이다. 없는 코드는 `SPECIES_NOT_FOUND`(400)를 돌려준다.
- **상태**: `PetStatus`(`TOGETHER`, `PASSED`)는 저장하되, 클라이언트가 직접 바꿀 수 없다. 이별 날짜를 설정하면 `PASSED`, 지우면 `TOGETHER`로 엔티티 메서드가 함께 바꾼다.
- **날짜 검증**: 생일, 입양일, 이별 날짜는 오늘(Asia/Seoul) 이후일 수 없다. 순서는 생일 ≤ 입양일, 생일 ≤ 이별 날짜, 입양일 ≤ 이별 날짜다(같은 날은 허용, 모르는 날짜(null)는 비교하지 않음). 어긋나면 `INVALID_INPUT`과 이유 메시지를 돌려준다. "오늘"은 `ClockConfig`의 `Clock` 빈으로 서비스가 구해 엔티티에 인자로 넘긴다. 엔티티는 시계를 모르므로 단위 테스트에서 날짜를 상수로 고정할 수 있다.
- **이유 메시지**: 같은 `INVALID_INPUT`이라도 어느 필드가 왜 틀렸는지 알려 주도록 `BusinessException(ErrorCode, message)` 생성자를 추가하고, `GlobalExceptionHandler.handleBusiness`가 예외 메시지를 응답에 싣게 했다. 기존 생성자는 오류 코드의 기본 메시지를 쓰므로 2단계 응답은 그대로다.
- **PATCH**: 보내지 않은(null) 필드는 그대로 둔다. 이별 날짜 취소는 `clearPassedDate: true`로 한다. `passedDate`와 함께 보내면 400이다. 품종은 글자 칸이라 빈 문자열(`""`)을 "지움"으로 해석한다. 종(`speciesCode`)은 수정할 수 없다. 4단계부터 아바타와 월드가 종에 묶이기 때문이다.
- **습관·성격**: `PetTrait`(`category`: `PERSONALITY, HABIT, FAVORITE, SPEECH`, `content`)는 `Pet`만 참조하는 단방향이다. PUT은 기존 행을 일괄 삭제하고 새 목록을 저장한다. 7단계 대화 프롬프트의 재료가 되므로 비용 통제를 위해 최대 30개, 항목당 200자로 제한한다.
- **삭제**: 반려동물을 삭제하면 습관·성격을 먼저 지우고 반려동물을 지운다. 회원 탈퇴는 `MemberService.delete`가 `MemberDeletedEvent`를 발행하고, `pet` 모듈의 리스너가 같은 트랜잭션 안에서 그 회원의 반려동물을 모두 지운다. 2차에서는 사진 리스너가 같은 방식으로 붙는다.
- **추가한 오류 코드**: `PET_NOT_FOUND`(404), `SPECIES_NOT_FOUND`(400)
- **경로 변수 타입 오류**: `/api/pets/abc`처럼 숫자 자리에 문자가 오면 기존에는 마지막 `Exception` 핸들러로 떨어져 500이었다. `MethodArgumentTypeMismatchException` 핸들러를 추가해 400 `INVALID_INPUT`으로 바꿨다.
- **연관관계**: `Pet → Member`, `Pet → Species`, `PetTrait → Pet` 모두 `@ManyToOne(LAZY)` 단방향이다. 응답에 종 이름이 필요한 조회(`findByIdAndMemberId`, 목록)만 `@EntityGraph`로 종을 함께 읽는다. `open-in-view=false`라 서비스 밖에서 지연 로딩할 수 없기 때문이다. PostgreSQL은 외래키에 인덱스를 자동으로 만들지 않으므로 `pet.member_id`, `pet_trait.pet_id`에 인덱스를 선언했다.
- **종 조회 공개**: `GET /api/species`는 로그인 없이 허용한다(가입 전 화면에서도 쓸 수 있게). GET만 열었다.
- **하루 메시지 관련 컬럼**(`message_enabled`, `message_paused_until`)은 6단계에서 추가한다. 쓰는 곳이 없는 컬럼을 미리 두지 않는다.

### 구현 중 발견하고 고친 것

- **테스트가 운영과 다른 설정으로 돌고 있었다.** `src/test/resources/application.properties`가 main의 같은 이름 파일을 덧붙이지 않고 **대신**하기 때문에, 테스트에서는 `spring.jpa.open-in-view`가 기본값 `true`였다(테스트 로그에 경고가 찍혀 있었다). 그래서 `@EntityGraph`를 빼서 운영이라면 `LazyInitializationException`이 날 코드도 테스트에서는 통과했다. 테스트 설정에 `spring.jpa.open-in-view=false`를 추가했고, 이제 같은 실수가 테스트에서 실패한다. 2단계부터 있던 문제다.
- **PATCH 테스트가 저장 여부를 확인하지 않았다.** PATCH 응답은 메모리의 엔티티로 만들어서, `update`의 `@Transactional`을 지워(클래스의 `readOnly` 트랜잭션이 적용되어 flush되지 않음) 저장이 안 돼도 처음 쓴 테스트는 통과했다. 수정 후 GET으로 다시 조회하는 확인을 추가했다.
- **`@TransactionalEventListener`는 이 구조에서 쓸 수 없다.** 탈퇴 리스너를 커밋 후 실행으로 바꿔 보면 서버가 기동하지 않는다. 클래스에 `@Transactional`이 붙은 빈의 메서드에 `@TransactionalEventListener`를 달면 Spring이 거부한다(`REQUIRES_NEW`/`NOT_SUPPORTED`만 허용). 같은 트랜잭션에서 지우는 `@EventListener` 선택을 유지하고, 커밋 후 작업이 필요해지면 별도 클래스에 둔다.
- **탈퇴 시 코드 순서와 SQL 순서**: `publishEvent`와 `memberRepository.delete`의 순서를 바꿔도 지금은 통과한다. 회원 DELETE는 flush까지 미뤄지고 리스너의 일괄 삭제는 즉시 실행되기 때문이다. 하지만 중간에 flush가 끼면 외래키 위반(500)이 나는 것을 확인했다. 이 우연에 기대지 않도록 "발행 후 삭제" 순서를 유지한다.

### 검증

- 테스트 46개 통과 (신규: `PetTest` 10개, `PetApiTest` 17개)
- 로컬 PostgreSQL 17로 서버를 띄워 확인: 종 초기화, 등록·목록·수정·재조회, 습관 교체, 미래 날짜 400, 경로 타입 오류 400, 탈퇴 시 반려동물·습관 연쇄 삭제, 인덱스 생성

### 고려한 제약 사항

- 스키마는 아직 `ddl-auto=update`다. 새 테이블과 컬럼 추가는 자동으로 되지만, 컬럼 삭제나 이름 변경은 반영되지 않는다.
- 테스트 DB는 H2(PostgreSQL 모드)다. 초기 데이터 방식은 두 DB에서 똑같이 동작해야 한다.
- 가족 공유(F15, 10단계)가 생기면 "소유자 = 회원 한 명"이 깨진다. 그래서 소유권 검사를 `getOwnedPet` 한 곳에 모아 두어, 그때 이 메서드만 바꾸면 되게 한다.
- 반려동물 수 제한은 두지 않는다. 비용이 드는 이미지 생성은 4단계 이후 사용자 단위로 제한한다.

### 추후 재검토가 필요하면 (선택)

- Flyway 도입 시: `SpeciesInitializer`를 마이그레이션 스크립트로 옮긴다.
- 가족 공유(F15) 도입 시: `getOwnedPet`을 "접근 가능한 회원인가"로 확장한다.
- 탈퇴 이벤트 리스너가 많아지고 파일 삭제처럼 되돌릴 수 없는 작업이 생기면(2차): DB 행 삭제는 지금처럼 같은 트랜잭션, 파일 삭제는 커밋 후(`@TransactionalEventListener(AFTER_COMMIT)`, `@Transactional`이 없는 별도 클래스)로 나눈다.
- 테스트 설정이 늘어나면: `application-test.properties` + `@ActiveProfiles("test")`로 바꿔 main 설정에 덧붙는 구조로 만든다(지금은 main 설정을 손으로 다시 적어야 한다).
- 사진처럼 한 번에 많이 저장하는 일이 생기면: IDENTITY 전략은 JDBC 배치 INSERT를 쓸 수 없으므로 SEQUENCE 전략을 검토한다.

## 1차 리뷰 반영 (PR #8)

상태: 확정 (2026-12-09)

### 문제 / 배경

PR #8에 GitHub Actions의 Gemini 자동 리뷰가 11개 항목을 남겼다. 코드와 대조해 다음 다섯 개를 반영한다. 번호는 리뷰 원문의 번호다.

| 번호 | 지적 | 확인 결과 |
| --- | --- | --- |
| 3-1 | 공백만 있는 이름이 빈 문자열로 저장됨 | **실제 버그.** `PetUpdateRequest`의 `@Pattern("(?s).*\\S.*")`에서 `\S`는 ASCII 공백만 공백으로 본다. 반면 `Pet.update`의 `strip()`은 유니코드 공백(`Character.isWhitespace`)을 지운다. 전각 공백 `"　"`은 검증을 통과한 뒤 `""`로 저장된다. |
| 1-1 | 습관 전체 교체(PUT)를 동시에 하면 중복 저장 | **실제로 일어날 수 있다.** 요청 A의 미커밋 INSERT는 요청 B의 DELETE에 보이지 않는다. 그래서 둘 다 커밋되면 두 목록이 합쳐지고 30개 제한도 넘을 수 있다. 버튼 두 번 누르기나 재시도로 생긴다. |
| 2-1 | species가 필요 없는 곳에서도 JOIN | 맞다. 성능 영향은 작지만 1-1과 4-1을 고치면서 조회 메서드를 용도별로 나누므로 함께 정리한다. |
| 2-2 | 탈퇴 리스너의 트랜잭션 전제가 코드로 강제되지 않음 | 맞다. "탈퇴 트랜잭션 안에서만 실행된다"는 전제가 주석으로만 있다. |
| 4-1 | Controller가 `@EntityGraph`에 암묵적으로 의존 | 맞다. 지금은 동작하지만, 새 조회 경로에서 `@EntityGraph`를 빠뜨리면 실행 중에 `LazyInitializationException`이 난다. 2차(사진·앨범)에서 조회 경로가 늘어나기 전에 정리한다. |

반영하지 않는 항목과 이유:

- **1-2 종 초기화 동시 기동**: 서버가 한 대다. Flyway를 도입할 때 함께 해결한다(1차 "추후 재검토"에 이미 있음).
- **2-2의 `flushAutomatically`**: 탈퇴 리스너의 일괄 삭제 앞에는 flush되지 않은 변경이 없다(회원은 읽기만 했다). Hibernate는 기본 flush 모드(AUTO)에서 쿼리 전에 관련 변경을 먼저 내보낸다. 붙여도 바뀌는 것이 없어 넣지 않는다.
- **3-2 생일·입양일 지우기**: 버그가 아니라 기획 판단이다. 필요해지면 `clearPassedDate`와 같은 방식으로 추가한다.
- **4-2 `memberId` null**: `anyRequest().authenticated()`가 막고 있고 `토큰_없이_등록하면_401` 테스트가 이를 지킨다.
- **5 테스트 제안**: ②는 `PetTest.수정_후의_날짜_조합도_검증한다`가, ③은 `PetApiTest.탈퇴하면_..._남의_것은_남는다`가 이미 다룬다. ① 동시성 테스트는 1-1과 함께 추가한다.
- **리뷰 해설 정정**: 해설에서 "`@NotBlank`도 같은 구멍이 있을 수 있다"고 했다. 그러나 Hibernate Validator 9.1.5의 `@NotBlank`는 `String.isBlank()`로 판정한다(소스로 확인). `isBlank()`와 `strip()`은 같은 공백 정의를 쓰므로 등록(`PetCreateRequest`)과 습관 내용(`PetTraitsRequest`)은 안전하다.

### 검토한 대안

| 주제 | 대안 | 비고 |
| --- | --- | --- |
| 3-1 공백 판정 | 정규식에 `U` 플래그(`(?sU)`) | 리뷰 제안. `\s`가 유니코드 White_Space 기준이 되지만 `Character.isWhitespace`와 완전히 같지는 않다(예: `\u001C`~`\u001F`는 `strip()`이 지우지만 White_Space가 아니다). 정의가 여전히 두 개다. |
|  | 정규식을 `\P{javaWhitespace}`로 (선택) | `\p{javaWhitespace}`는 정확히 `Character.isWhitespace`다. `strip()`·`isBlank()`·`@NotBlank`와 공백 정의가 하나로 맞는다. |
|  | DTO 검증을 지우고 엔티티만 검사 | 동작은 되지만 "보냈다면 비어 있으면 안 된다"는 규칙이 요청 형식에서 안 보인다. |
|  | 엔티티 방어 검사 추가 (선택, 위와 함께) | DTO를 거치지 않는 경로(다른 서비스, 테스트)에서도 "이름은 비어 있지 않다"는 불변식이 지켜진다. `PetTrait.content`도 같은 처리를 한다. |
| 1-1 동시 교체 | `synchronized`나 애플리케이션 락 | 서버가 여러 대가 되면 무의미하다. |
|  | 낙관적 락(`@Version`을 `Pet`에) | PUT 습관 교체는 `Pet` 행을 바꾸지 않으므로 버전이 오르지 않는다. 억지로 올려야 하고, 충돌 시 재시도 처리를 클라이언트나 서버가 떠안는다. |
|  | `(pet_id, ...)` 유니크 제약 | 습관은 같은 내용을 여러 번 적을 수 있는 목록이라 걸 키가 없다. |
|  | 부모 `Pet` 행에 비관적 락 `PESSIMISTIC_WRITE` (선택) | `SELECT ... FOR UPDATE`. 같은 반려동물에 대한 교체만 줄을 세운다. 습관이 0개여도 잠글 대상(`Pet`)이 있다. 교체는 짧은 작업이라 대기 시간이 짧다. |
| 2-1 조회 메서드 | `getOwnedPet` 하나 유지 | 단순하지만 모든 경로가 species JOIN을 한다. |
|  | 용도별 메서드로 분리하되 모두 `PetService` 안에 둠 (선택) | 소유권 조건(`id + memberId`)이 여전히 `PetService` 한 클래스에 모여 있어, 가족 공유(F15) 때 이 클래스만 고치면 된다는 1차 원칙이 유지된다. |
| 2-2 리스너 전파 | 그대로 `REQUIRED` | 트랜잭션 없이 불리면 혼자 새 트랜잭션을 만들어 실행된다. 탈퇴와 롤백을 공유하지 않는다는 사실이 조용히 숨는다. |
|  | `Propagation.MANDATORY` (선택) | 진행 중인 트랜잭션이 없으면 즉시 예외. 전제가 깨지는 순간 실패로 드러난다. |
| 4-1 DTO 변환 위치 | Controller에서 변환 (현행) | Service가 엔티티를 넘기므로 "무엇을 미리 읽어야 하는지"를 Controller가 알아야 한다. |
|  | Service가 트랜잭션 안에서 DTO로 변환해 반환 (선택) | 변환 시점에 영속성 컨텍스트가 살아 있다. Controller는 엔티티를 모른다. |
|  | `open-in-view=true`로 되돌림 | 1차에서 끈 이유(요청 내내 DB 연결 점유, 지연 로딩 버그 은폐)가 그대로다. |

### 선택한 방법과 이유

- **3-1 공백**
  - `PetUpdateRequest.name`의 정규식을 `(?s).*\P{javaWhitespace}.*`로 바꾼다. 검증과 `strip()`이 같은 공백 정의를 쓰게 하는 것이 핵심이다.
  - `Pet` 생성자·`update`와 `PetTrait` 생성자에서 `strip()` 결과가 비어 있거나 값이 null이면 `INVALID_INPUT`(400)을 던진다. DTO 검증은 "빨리, 친절하게 거절"하는 1차 방어선이고, 엔티티 검사가 "어떤 경로로 와도 깨지지 않는" 최종 규칙이다.
- **1-1 동시 교체**
  - `PetRepository`에 `@Lock(PESSIMISTIC_WRITE)` 조회 메서드를 추가하고, `PetTraitService.replaceTraits`가 이 메서드로 반려동물을 읽는다. 잠금은 트랜잭션이 끝날(커밋·롤백) 때 풀린다.
  - `PetService.delete`도 같은 잠금으로 읽는다. 삭제와 교체가 겹치면 교체가 이미 지워진 반려동물에 습관을 넣으려다 외래키 위반(500)이 날 수 있다. 줄을 세우면 삭제가 먼저면 교체는 404, 교체가 먼저면 삭제가 기다렸다가 모두 지운다.
- **2-1 조회 분리** (`PetService` 안의 소유권 메서드)

  | 메서드 | 저장소 호출 | 쓰는 곳 |
  | --- | --- | --- |
  | `getOwnedPet` (species 포함) | `findWithSpeciesByIdAndMemberId` (`@EntityGraph`) | 상세 조회, 수정 |
  | `getOwnedPetForUpdate` (잠금) | `findByIdAndMemberIdForUpdate` (`@Lock`) | 습관 교체, 반려동물 삭제 |
  | `verifyOwnership` (존재만) | `existsByIdAndMemberId` | 습관 조회 |

  세 메서드 모두 "남의 것과 없는 것은 똑같이 `PET_NOT_FOUND`(404)"를 지킨다. 기존 `findByIdAndMemberId`는 이름이 바뀌므로 없어진다.
- **2-2** `PetService.onMemberDeleted`에 `@Transactional(propagation = Propagation.MANDATORY)`를 붙인다.
- **4-1 DTO 변환**
  - Controller가 부르는 서비스 메서드는 DTO를 반환한다: `PetService.register`·`getMyPets`·`getDetail`·`update`는 `PetResponse`(목록은 `List<PetResponse>`), `PetTraitService.getTraits`·`replaceTraits`는 `PetTraitsResponse`.
  - 다른 서비스가 쓰는 소유권 메서드(`getOwnedPet` 등)는 엔티티를 반환한다. 같은 트랜잭션 안에서만 쓰이기 때문이다.
  - Controller는 `PetResponse.from`을 부르지 않는다. 엔티티 import가 Controller에서 사라진다.

### 테스트 계획

- `PetTest`: 전각 공백 이름으로 생성·수정하면 거부. `PetTrait` 내용도 같다.
- `PetApiTest`: `PATCH`에 `"name":"　"`을 보내면 400이고 이름이 그대로다.
- 동시성 테스트(새 클래스): 습관이 0개인 반려동물에 대해
  1. 스레드 A가 트랜잭션을 열고 `replaceTraits`(5개)를 실행한 뒤, 커밋하지 않고 멈춘다.
  2. 스레드 B가 `replaceTraits`(5개)를 호출한다. 잠금 때문에 **기다려야 한다**(일정 시간 끝나지 않음을 확인).
  3. A를 커밋시키면 B가 진행해 A의 5개를 지우고 자기 5개를 넣는다. **최종 5개**여야 한다.
  - 잠금을 빼면 이 테스트가 실패(10개)하는지 개발 중에 확인하고 결과를 확정본에 적는다. 실패하지 않는 동시성 테스트는 아무것도 지키지 않기 때문이다.
- 기존 테스트 46개가 모두 통과해야 한다. API 응답 형태는 바뀌지 않는다.

### 구현 중 달라진 점과 발견한 것

- **잠금 조회에도 `MANDATORY`를 붙였다.** 설계안은 탈퇴 리스너에만 붙이기로 했다. 그런데 `getOwnedPetForUpdate`를 트랜잭션 없이 부르면 잠금을 얻자마자 풀린다. 에러 없이 보호만 사라지므로 탈퇴 리스너와 같은 이유로 강제했다. 단, 같은 클래스 안의 호출(`PetService.delete` → `getOwnedPetForUpdate`)은 프록시를 거치지 않아 검사되지 않는다. `delete`가 `@Transactional`이라 문제는 없다.
- **4-1의 대가를 실험으로 확인했다.** DTO 변환이 트랜잭션 안으로 들어가자, 목록 조회의 `@EntityGraph`를 지워도 테스트가 통과했다. 대신 종을 읽는 SELECT가 따로 나갔다(N+1). 1차에서는 같은 실수가 `LazyInitializationException`으로 바로 드러났다. 이제 `@EntityGraph`는 "동작의 조건"이 아니라 "성능 최적화"다. 응답이 깨지는 것보다 쿼리가 느는 쪽이 낫다고 보고 설계를 유지했다. 쿼리 수 검증은 "추후 재검토"에 추가했다. 이 실험을 근거로 적힌 01강·08강의 설명도 고쳤다.
- **동시성 테스트가 실제로 지켜 주는지 확인했다.** `@Lock`을 주석 처리하자 B가 기다리지 않고 끝났고, 습관이 10개 저장되었다(`Expected size: 5 but was: 10`). 잠금을 되돌리면 통과한다.
- **공백 판정을 문자별로 확인했다.** JDK로 직접 실행해 보니 `\P{javaWhitespace}`는 시험한 모든 문자(U+0020, U+0009, U+3000, U+00A0, U+001C, U+200B, U+0000)에서 `isBlank()`와 정확히 반대로 판정했다. 리뷰 제안인 `(?U)\S`는 U+001C에서 어긋났다(`strip()`은 지우는데 정규식은 통과).
- **실제 SQL을 확인했다.** 잠금 조회는 `... where p1_0.id=? and p1_0.member_id=? for update`, 소유권 확인은 `select p1_0.id from pet p1_0 where ... fetch first ? rows only`, 상세 조회는 `pet join species`로 나간다.
- **테스트 컨텍스트**: 동시성 테스트는 MockMvc를 쓰지 않지만 `@AutoConfigureMockMvc`를 붙였다. 다른 통합 테스트와 같은 스프링 컨텍스트(같은 H2)를 재사용하게 하기 위해서다. 설정이 다르면 컨텍스트가 하나 더 뜨고, 같은 이름의 인메모리 H2에 스키마를 다시 만든다. (`PawgeunApplicationTests`는 원래부터 별도 컨텍스트를 띄운다. 이번 범위 밖이다.)

### 검증

- 테스트 51개 통과 (1차 46개 + 신규 5개)
  - `PetTest` +2: 유니코드 공백 이름 거부(생성·수정), 습관 내용 공백 거부
  - `PetApiTest` +2: 전각 공백 이름 PATCH 400 후 이름 유지, 탈퇴 리스너를 트랜잭션 밖에서 부르면 `IllegalTransactionStateException`이 나고 아무것도 지워지지 않음
  - `PetTraitConcurrencyTest` 1: `CountDownLatch`로 A를 커밋 직전에 세우고 B가 대기하는지, 최종 5개가 모두 B의 것인지 확인
- API 응답 형태는 바뀌지 않았다(기존 API 테스트가 그대로 통과).
- 당시에는 H2로만 확인했다. 이후 2회차 반영 중 **PostgreSQL 17에서 전체 테스트를 돌려 모두 통과함을 확인했다**(2회차 섹션의 "검증" 참조). 이 회차의 잠금 동작(습관 교체, 삭제)도 PostgreSQL에서 통과했다.

### 고려한 제약 사항

- 테스트 DB는 H2(PostgreSQL 모드)다. `SELECT ... FOR UPDATE`와 행 잠금 대기는 H2에서도 동작하지만 기본 대기 시간이 PostgreSQL과 다르다. 테스트는 잠금 대기가 H2의 대기 한도 안에서 끝나게 짠다. 같은 테스트가 PostgreSQL 17에서도 통과함을 확인했다.
- PostgreSQL은 기본 설정에서 잠금을 무한정 기다린다. 습관 교체는 짧은 작업이라 지금은 문제없지만, 잠금을 잡은 채 외부 호출(이미지 생성 등)을 하는 코드가 생기면 대기 한도를 정해야 한다.
- 비관적 락은 같은 반려동물에 대한 요청만 줄 세운다. 다른 반려동물이나 다른 회원의 요청에는 영향이 없다.
- 강의 문서(`docs/lectures/03-pet-album/`)의 코드 인용이 바뀌었다. 01·02·03·05·07·08강과 README를 고쳤고, 새 개념은 [09강](../lectures/03-pet-album/09-race-condition-and-pessimistic-lock.md)(경쟁 조건과 비관적 락), [10강](../lectures/03-pet-album/10-whitespace-and-validation-consistency.md)(공백 정의 불일치), [11강](../lectures/03-pet-album/11-transaction-boundary-and-dto.md)(트랜잭션 안의 DTO 변환과 `MANDATORY`)으로 추가했다. 2차 강의는 16강부터 시작한다(12~14강은 반영하지 않은 항목의 상세 분석, 15강은 3회차 반영에 썼다).

### 추후 재검토가 필요하면 (선택)

- PATCH 동시 수정: 두 사람이 같은 반려동물을 동시에 PATCH하면 나중 요청이 앞 요청의 변경을 덮어쓴다(lost update). 가족 공유(F15)로 여러 사람이 같은 반려동물을 고치게 되면 `@Version` 낙관적 락을 검토한다.
- 서버를 여러 대로 늘리거나 Flyway를 도입할 때: 1-2(종 초기화 경쟁)를 처리한다.
- 2차에서 사진 목록처럼 개수가 많은 조회가 생길 때: `@EntityGraph` 누락이 더는 예외로 드러나지 않으므로, 쿼리 수를 세는 테스트(Hibernate 통계 또는 datasource-proxy)를 검토한다.
- 보이지 않는 글자(U+200B 폭 없는 공백, U+00A0)만으로 된 이름은 빈 문자열이 아니어서 지금도 저장된다. 필요해지면 "보이는 글자가 하나 이상" 규칙을 엔티티에 더한다.

## 1차 리뷰 반영 2회차 (PR #8)

상태: 확정 (2026-12-09)

### 문제 / 배경

리뷰 반영을 푸시하자 Gemini가 14개 항목의 2차 리뷰를 올렸다. 코드와 대조해 다섯 항목을 반영한다(번호는 2차 리뷰 원문 기준).

| 번호 | 지적 | 확인 결과 |
| --- | --- | --- |
| 1-① | 수정(PATCH)에 잠금이 없어, 삭제와 겹치면 500 | **맞다. 지난 반영의 빈틈이다.** 지난번에 "같은 데이터를 고치는 모든 쓰기 경로가 같은 열쇠를 쓴다"는 원칙을 세우고도 PATCH는 "한 행 UPDATE라 괜찮다"며 뺐다. 수정이 반려동물을 읽은 직후 삭제가 커밋되면 UPDATE가 0행이 되어 `ObjectOptimisticLockingFailureException`이 나고, 이 예외는 처리기가 없어 500이 된다. |
| 1-① (일부) | 동시 수정으로 생일 > 입양일이 저장됨 | **틀렸다.** Hibernate는 `@DynamicUpdate`가 없으면 모든 칸을 써서 나중 요청이 행 전체를 덮어쓰고, 최종 상태는 나중 요청이 검증한 상태 그대로다. 날짜 규칙은 깨지지 않는다. 실제 문제는 앞 요청의 변경이 사라지는 lost update이고, 잠금을 걸면 함께 해결된다. |
| 2-③ | 등록·습관의 `@NotBlank`가 전각 공백을 통과시킴 | **틀렸다.** 지난번 Hibernate Validator 9.1.5 소스에서 `isBlank()` 판정임을 확인했다. 다만 근거가 테스트로 남아 있지 않아 같은 지적이 반복될 수 있다. 또 리뷰가 말한 `fieldErrors` 형식은 이 프로젝트에 없다(오류 응답은 `INVALID_INPUT`과 메시지 문자열 하나다). |
| 4-① | `SpeciesService`만 엔티티를 반환 | 맞다. 1차 리뷰 반영 때 정한 "컨트롤러는 엔티티를 모른다" 규칙에서 빠진 곳이다. |
| 3-① | 엔티티·서비스가 개수(30)와 길이(200)를 검사하지 않음 | 원칙상 맞다. 10강에서 "엔티티가 최종 방어선"이라고 했는데 공백에만 적용했다. 리뷰가 놓친 같은 빈틈이 더 있다: 이름(20자), 품종(30자)도 엔티티가 길이를 검사하지 않는다. 지금은 HTTP 외 호출 경로가 없어 실제 영향은 없다. |
| 4-② | `PetTrait`이 `Pet.requireText`를 빌려 씀 | 맞다. 두 엔티티가 서로 결합한다. 3-①의 길이 검사를 넣으면 공통 검증이 더 늘어나므로 함께 정리한다. |

반영하지 않는 항목과 이유:

- **1-② `saveAll` 개별 INSERT**: 1차 기록의 "추후 재검토"(SEQUENCE 전략)에 이미 있다. 최대 30개라 영향이 없다.
- **1-③ 종 목록 캐싱**: 행이 1개인 테이블이다. 캐시는 "종을 추가했는데 안 보이는" 새 문제를 만든다. 트래픽이 생긴 뒤 `Cache-Control` 헤더부터 검토한다.
- **2-① 등록 ↔ 탈퇴 경쟁**: 같은 사람이 등록과 탈퇴를 동시에 눌러야 한다. 데이터는 깨지지 않고(INSERT가 외래키로 거부됨) 응답이 500일 뿐이다. 회원 행까지 잠그는 것은 과하다. 필요하면 `DataIntegrityViolationException`을 409로 바꾸는 전역 처리기로 대응한다.
- **2-② 종 초기화 경쟁**: 1차 리뷰 1-2와 같다. Flyway 도입 때 처리한다.
- **2-④ 같은 클래스 내부 호출과 `MANDATORY`**: 09강 함정 6, 11강 함정 1에 이미 있다.
- **3-② 중복 습관 허용**: 의도한 사양이다(같은 내용을 여러 번 적을 수 있는 목록).
- **4-③ 지움 규약 불일치**: 1차 기록과 03강에 이유가 있다.
- **4-④ 오류 메시지의 필드명**: 지금 메시지를 읽는 쪽은 앱 개발자다. 사용자 화면에 그대로 띄우기로 하면 다시 검토한다.

### 검토한 대안

| 주제 | 대안 | 비고 |
| --- | --- | --- |
| 1-① 수정의 잠금 | 수정을 잠금 없이 두고 `ObjectOptimisticLockingFailureException`을 404/409로 변환 | 삭제와의 충돌만 응답 코드로 해결한다. 두 수정이 겹칠 때 앞 변경이 사라지는 lost update는 그대로다. |
|  | `Pet`에 `@Version` 낙관적 락 | 삭제 충돌과 lost update를 모두 잡지만, 모든 PATCH가 충돌 시 재시도를 처리해야 하고 응답에 버전을 실어야 한다. 지금 규모에는 과하다. |
|  | `getOwnedPet`(species 조인)에 `@Lock`을 얹음 | 리뷰는 "`FOR UPDATE`가 조인한 `species` 행까지 잠가 같은 종의 모든 사용자의 수정이 한 줄로 선다"고 경고했다. **구현 후 PostgreSQL에서 확인하니 순수 `FOR UPDATE`는 사실이지만, Hibernate가 PostgreSQL에서 만드는 SQL(`for no key update of p1_0`)은 종 행을 잠그지 않았다.** 그래서 이 경고는 이 스택에는 해당하지 않는다("구현 중 달라진 점과 발견한 것" 참조). |
|  | 기존 잠금 조회(`getOwnedPetForUpdate`)를 그대로 사용 (선택) | `Pet`만 잠근다. 응답을 만들 때 종 이름은 지연 로딩으로 SELECT 1번이 더 나간다(11강: 트랜잭션 안이라 안전). 수정은 삭제·교체와 같은 열쇠를 쓰게 된다. |
| 2-③ 증명 방법 | 소스 인용만 남김 | 라이브러리 구현이 바뀌면 알 수 없다. |
|  | 등록 API와 습관 PUT에 `"\u3000"`을 보내는 통합 테스트 (선택) | 오류 응답은 메시지 문자열뿐이므로, 검증이 막으면 `content: ...`, 엔티티가 막으면 `content는 ...`로 메시지 모양이 다르다. 이 모양으로 "어디서 막혔는지"를 확인한다. |
| 3-① 길이·개수 검사 위치 | Bean Validator를 서비스에서 직접 호출 (`Validator.validate(entity)`) | 엔티티에 `@Size`를 달아 규칙을 한 곳에 모을 수 있지만, 검증 실패가 `ConstraintViolationException`으로 나가 응답 형식을 따로 맞춰야 한다. |
|  | JPA 엔티티 리스너(`@PrePersist`) | 저장 시점에야 실패해 이유 메시지가 늦고, 엔티티 단위 테스트(DB 없음)에서 확인할 수 없다. |
|  | 생성자·`update`에서 직접 검사 (선택) | 기존 `requireText`와 같은 방식이다. DB 없이 단위 테스트가 가능하고, 메시지를 이유와 함께 줄 수 있다. |
| 3-① 길이 상수 | DTO(`@Size(max = 20)`)와 엔티티에 숫자를 각각 적음 | 한쪽만 바꾸면 어긋난다. |
|  | 엔티티에 상수 하나를 두고 DTO와 컬럼 길이가 같이 참조 (선택) | `PetTrait.MAX_CONTENT_LENGTH`가 이미 이 방식이다. `Pet`에도 `NAME_MAX_LENGTH`, `BREED_MAX_LENGTH`를 두고 DTO, `@Column(length)`, 엔티티 검사가 모두 같은 상수를 쓴다. |
| 3-① 개수 검사 위치 | `PetTrait`(엔티티)가 검사 | 엔티티는 "목록 전체"를 모른다. 한 개씩만 안다. |
|  | `PetTraitService.replaceTraits`가 검사 (선택) | 목록 규칙은 목록을 아는 쪽에 둔다. null 목록도 여기서 막는다. DTO의 `@Size(max=30)`은 그대로 두어 HTTP에서는 빨리 거절한다. |
| 4-② 공통 검증 위치 | `Pet`에 둔 채 `PetTrait`이 참조 (현행) | 두 엔티티가 결합한다. |
|  | `global` 아래 유틸 클래스 `DomainPreconditions` (선택) | 모듈과 무관한 문자열 검증이다. 2차의 사진·앨범 엔티티도 같은 규칙을 쓰게 된다. `global.exception`이 의존 방향 맨 아래라 `BusinessException`을 쓰기 좋다. |
|  | Apache Commons Lang `Validate` | 의존성이 하나 늘고, 오류를 `BusinessException`(이유 메시지, 400)으로 바꾸려면 감싸야 한다. |

### 선택한 방법과 이유

- **1-① 수정의 잠금**
  - `PetService.update`가 `getOwnedPetForUpdate`로 반려동물을 읽는다. 수정, 삭제, 습관 교체가 모두 같은 열쇠를 쓰게 되어 09강의 원칙("같은 데이터를 고치는 모든 쓰기 경로가 같은 열쇠")이 문자 그대로 지켜진다.
  - 수정과 삭제가 겹치면 수정은 삭제가 끝날 때까지 기다린 뒤 404(`PET_NOT_FOUND`)를 받는다. 500은 사라진다. 두 수정이 겹치면 차례로 실행되어 lost update도 없어진다.
  - 잠금 조회에는 species를 조인하지 않는다. 종 이름은 응답을 만들 때 단건 SELECT로 읽는다. (설계 때는 리뷰의 경고를 이유로 들었으나 구현 후 그 이유가 이 스택에서는 성립하지 않음을 확인했다. 그래도 조인하지 않은 채 둔다. 이유는 아래 "구현 중 달라진 점"에 있다.)
  - 상세 조회(GET)는 잠그지 않는다. 그래서 `getOwnedPet`(species 조인)은 `getDetail` 전용이 된다.
- **2-③** `PetApiTest`에 두 테스트를 추가한다. 등록의 이름과 습관 내용에 `"\u3000"`을 보내 400이고 메시지가 `name: ...`, `traits[0].content: ...` 모양(검증이 막음)인지 확인한다. 엔티티까지 가지 않았다는 뜻이다.
- **4-①** `SpeciesService.getAll()`이 `List<SpeciesResponse>`를 반환하고, `SpeciesController`는 그대로 돌려준다.
- **3-①**
  - `Pet.NAME_MAX_LENGTH = 20`, `Pet.BREED_MAX_LENGTH = 30`을 두고, `@Column(length)`, `PetCreateRequest`·`PetUpdateRequest`의 `@Size`, 엔티티 검사가 모두 이 상수를 쓴다. 습관 내용은 기존 `PetTrait.MAX_CONTENT_LENGTH`를 쓴다.
  - 엔티티(생성자, `update`)가 이름, 품종, 습관 내용의 길이를 검사한다. 초과하면 `INVALID_INPUT`(400)과 이유 메시지를 던진다.
  - 길이는 `strip()` 뒤 값으로 검사한다. DTO의 `@Size`는 원문 길이로 세므로 앞뒤 공백이 많은 입력은 DTO에서는 걸리지만 엔티티에서는 통과할 수 있다. 엔티티가 더 관대하다는 점이므로 문제가 없다. 단 DB 컬럼에는 `strip()`한 값이 저장되므로 컬럼 길이를 넘을 일이 없다.
  - `PetTraitService.replaceTraits`가 목록이 null이거나 30개를 넘으면 400을 던진다. 새 목록 검사는 잠금을 얻기 전에 한다(잠그지 않고 거절할 수 있는 요청은 기다리게 하지 않는다).
- **4-②** `org.example.pawgeun.global.validation.DomainPreconditions`에 `requireText(value, field)`와 `requireMaxLength(value, field, max)`를 두고, `Pet.requireText`를 옮긴다. `Pet`과 `PetTrait`이 모두 이 유틸을 쓴다. 규칙은 그대로다(`isBlank()`와 `strip()`은 같은 공백 정의를 쓴다).

### 테스트 계획

- `PetTest`: 이름 21자, 품종 31자, 습관 내용 201자를 거부한다. 경계값(20자, 30자, 200자)은 허용한다. `update`에서도 같다.
- `DomainPreconditionsTest`(순수 단위): `requireText`(null, 빈 문자열, `"\u3000"`, 앞뒤 공백 정리), `requireMaxLength`(경계 포함).
- `PetApiTest`: 등록 이름과 습관 내용에 `"\u3000"` → 400, 메시지가 검증 처리기 모양. `GET /api/species` 응답은 그대로.
- `PetTraitServiceTest`: `replaceTraits`에 null 목록, 31개 목록을 직접 넘기면 400(HTTP를 거치지 않는 호출 경로를 확인).
- 동시성 테스트(`PetTraitConcurrencyTest`에 추가하거나 같은 패턴의 새 테스트): A가 삭제를 마치고 커밋 직전에 멈춘 사이 B가 수정을 요청하면 **기다리고**, A 커밋 후 404를 받는다. 잠금을 빼면 B가 기다리지 않고 `ObjectOptimisticLockingFailureException`(500)이 나는지 개발 중에 확인한다. 같은 방식으로 두 수정이 겹칠 때 둘 다 반영되는지(lost update가 없는지)도 확인한다.
- 기존 51개 테스트가 모두 통과해야 한다. API 응답 형태는 바뀌지 않는다.

### 구현 중 달라진 점과 발견한 것

- **설계안대로 구현했다.** 바뀐 선택은 없다. 아래는 구현 중 확인한 사실이다.
- **리뷰의 "불변식 깨짐" 주장이 틀렸다는 근거를 SQL로 확인했다.** 잠금 없이 돌린 로그에 `update pet set adopted_date=?,birth_date=?,breed=?,member_id=?,name=?,...`가 찍혔다. Hibernate가 모든 칸을 쓴다는 증거다. 나중 요청이 행 전체를 덮어쓰므로 최종 상태는 나중 요청이 검증한 상태 그대로다. 사라지는 것은 앞 요청의 변경이다(lost update).
- **수정의 잠금을 뺀 채 동시성 테스트를 돌려 실패를 확인했다.** 두 테스트가 모두 실패했고, 삭제와 겹친 쪽은 리뷰가 예고한 `ObjectOptimisticLockingFailureException: Unexpected row count (expected row count 1 but was 0)`(500)이 재현됐다. 잠금을 되돌리면 통과한다.
- **PATCH의 실제 SQL을 확인했다.** `select ... from pet where id=? and member_id=? for update`(조인 없음) → `select ... from species where id=?` → `update pet ...` 순서다. 설계에서 예상한 대로 종 단건 SELECT가 1번 늘었다.
- **조인한 종 행이 잠기는지 PostgreSQL 17에서 직접 확인했고, 설계 때의 이유 하나가 틀렸음을 알았다.**
  - 순수 `FOR UPDATE` + 조인: 같은 종의 다른 반려동물을 잠그려는 요청과 종 행 UPDATE가 **2.1초 대기**했다(리뷰의 경고는 이 기준으로 맞다).
  - `FOR UPDATE OF p` + 조인: 대기 0.1초.
  - **Hibernate가 PostgreSQL에서 실제로 만드는 SQL**(`join fetch` + `PESSIMISTIC_WRITE`)은 `... join species ... for no key update of p1_0`이다. `OF p1_0`이 자동으로 붙고 잠금도 더 약한 `NO KEY UPDATE`라서, 조인해도 **종 행은 잠기지 않았다**(다른 반려동물 잠금 0.1초, 종 UPDATE 0.1초). 잠긴 반려동물을 가리키는 습관 INSERT도 막히지 않았다.
  - 결론: 이 프로젝트에서는 조인해도 안전했다. 조인하지 않은 선택의 비용은 쿼리 1개(종 단건 SELECT)다. 설계안의 "조인하면 종 행이 잠긴다"는 이유는 MySQL 등을 가정한 리뷰의 경고를 그대로 받아들인 것이었고, 이 스택에서는 틀렸다.
  - **그래도 조인하지 않은 채 유지한다.** ① 잠금 범위가 `Pet` 한 행이라 읽는 사람이 걱정할 것이 없다. ② DB나 Hibernate 버전이 바뀌면 안전이 사라질 수 있다. ③ 테스트 DB(H2)가 같은 SQL을 만드는지 확인하지 않았다. ④ 쿼리 1개의 비용은 작고 수정은 드물다. 쿼리를 아끼려면 `join fetch` + 잠금으로 바꾸되, 운영 DB와 같은 DB에서 `of p1_0` 포함 여부와 잠금 범위를 먼저 확인한다.
- **PostgreSQL 17에서 전체 테스트(62개)를 돌려 모두 통과했다**(동시성 테스트 3개 포함). 임시 컨테이너를 띄워 환경 변수(`SPRING_DATASOURCE_URL` 등)로 DB를 바꿨다. 지난 두 회차에서 "H2로만 확인했다"고 적은 빈틈이 메워졌다. 이 방식은 CI에 넣지 않았다.
- **오류 응답 구조 확인.** 리뷰가 말한 `fieldErrors` 형식은 이 프로젝트에 없다. 검증 실패(`handleValidation`)는 `필드: 메시지`, 엔티티 예외는 `필드는 비어 있을 수 없습니다.`로 같은 `INVALID_INPUT` 안에서 메시지 모양만 다르다. 2-③ 테스트는 이 모양으로 "검증 단계에서 막혔는가"를 확인한다.
- **습관 개수 검사 테스트는 존재하지 않는 petId를 쓴다.** 규칙 검사가 반려동물 조회(잠금)보다 먼저라서, 걸리면 404가 아니라 400이다. 30개는 검사를 통과해 404로 이어지는 것으로 경계를 확인했다.
- **새 동시성 테스트는 기존 `PetTraitConcurrencyTest`에 넣지 않고 `PetUpdateConcurrencyTest`로 분리했다.** 습관 교체 테스트에 수정 테스트가 섞이면 클래스 이름과 내용이 어긋난다. 설정은 같은 컨텍스트를 재사용하도록 `@AutoConfigureMockMvc`를 똑같이 붙였다.
- **강의 09강의 절 번호 오류(낙관적 락 비교가 "6절"이라고 적혀 있었으나 실제로는 7절)를 함께 고쳤다.**

### 검증

- 테스트 62개 통과 (직전 51개 + 신규 11개)
  - `DomainPreconditionsTest` 4: 공백(null, 빈 문자열, 전각 공백, 제어 문자), 길이 경계값, null 통과
  - `PetTest` +1: 이름 20/21자, 품종 30/31자, 습관 내용 200/201자(생성과 수정), 공백 뗀 길이
  - `PetApiTest` +2: 등록의 이름과 습관 내용에 전각 공백 → 400, 메시지가 검증 처리기 모양
  - `PetTraitServiceTest` 2: null 목록, 31개 목록 → 400(HTTP를 거치지 않는 호출), 30개는 통과해 404
  - `PetUpdateConcurrencyTest` 2: 삭제와 겹친 수정이 기다렸다가 404, 두 수정이 겹쳐도 두 변경이 모두 남음
- 기존 API 응답 형태는 바뀌지 않았다.
- PostgreSQL 17에서 같은 테스트 62개를 돌려 모두 통과했다(위 "구현 중 달라진 점" 참조). 임시 컨테이너로 한 번 확인한 것이고, CI에는 넣지 않았다.

### 고려한 제약 사항

- 수정이 잠금을 쓰면서 `PATCH`마다 `SELECT ... FOR UPDATE`와 종 단건 SELECT가 나간다(조인이 SELECT 한 번에 읽던 것보다 쿼리가 1개 늘어난다). 반려동물 수정은 드물고 한 사용자가 자기 것을 고치는 일이라 영향은 작다.
- PostgreSQL은 기본 설정에서 잠금을 무한정 기다린다(09강). 수정은 짧은 작업이라 지금은 문제없다.
- 길이 상수를 DTO가 엔티티에서 가져오면 DTO가 `domain` 패키지를 import한다. `PetTraitsRequest`가 이미 `PetTrait.MAX_COUNT`를 쓰는 방식 그대로다.
- 강의 문서 수정: 09강(PATCH를 "잠그지 않는 곳"에서 "잠그는 곳"으로, lost update 설명 갱신), 10강(`requireText`의 위치와 길이 검사 추가), 11강(`SpeciesService`도 DTO 반환, 상세 조회와 수정의 조회 구분), 08강(테스트 표), README(요청 흐름의 PATCH). 새 강의는 쓰지 않는다. 새 개념이 없고 기존 원칙을 빠진 곳에 적용하는 작업이기 때문이다. 대신 09강에 "수정이 왜 처음에 빠졌나"를 짧은 회고로 넣는다.

### 반영하지 않은 항목의 상세 분석 (2026-12-09 추가)

"반영하지 않는다"는 결정도 근거가 있어야 하므로, 2차 리뷰의 "Spring & JPA/DB 최적화"와 "동시성 및 예외 처리" 중 코드로 고치지 않은 항목을 H2와 PostgreSQL 17에서 직접 재현해 강의로 남겼다. 내용은 강의에 있고 여기에는 결론만 적는다. **모든 항목에서 결정은 바뀌지 않았다.** 다만 아래 세 가지는 분석 과정에서 알게 된 것이다.

| 리뷰 항목 | 강의 | 확인한 결론 |
| --- | --- | --- |
| 2-① 등록 ↔ 탈퇴 | [12강](../lectures/03-pet-album/12-check-then-act-and-db-constraints.md) 2절 | **순서에 따라 결과가 반대다.** 리뷰는 "등록이 실패"만 말했는데, 반대 순서에서는 **탈퇴가 실패**한다(JPA가 회원 DELETE를 커밋 직전으로 미루기 때문). 두 순서 모두 외래키가 지켜 줘서 데이터는 일관하다. H2와 PostgreSQL 모두 같다. |
| 2-② 종 초기화 | 12강 4절 | 리뷰가 제안한 "예외를 catch해서 무시"는 **같은 트랜잭션에서는 통하지 않는다.** Spring이 롤백 전용 표시를 해서 커밋 때 `UnexpectedRollbackException`이 나고(H2), PostgreSQL은 에러 난 트랜잭션을 아예 못 쓴다(`current transaction is aborted`). 통하는 방법은 `ON CONFLICT DO NOTHING`(PostgreSQL에서 확인), 트랜잭션 분리, Flyway 이관이다. |
| 1-② `IDENTITY`와 배치 | [13강](../lectures/03-pet-album/13-identity-batch-insert-and-reference-data-cache.md) 1절 | PostgreSQL에서 INSERT 준비 문장 수가 `IDENTITY`는 개수와 같고(30→30, 300→300), `SEQUENCE`는 비례하지 않았다(30→3, 300→7). 시간은 참고값이다(30개 29ms 대 11ms, 300개 166ms 대 26ms. 같은 기계의 DB라 왕복이 거의 없는 최선의 조건이다). |
| 1-③ 종 캐시 | 13강 2절 | 측정하지 않았다. 행이 1개라 이득이 작고 낡은 값 관리 비용이 크다. 필요하면 `Cache-Control` 헤더부터 시작한다. |
| 2-④ 내부 호출과 `MANDATORY` | [14강](../lectures/03-pet-album/14-spring-proxy-and-self-invocation.md) | 내부 호출에서 `MANDATORY`가 무시되는 것을 재현했다. 그런데 `delete`의 `@Transactional`을 지워 보니 **테스트가 실패했다**(H2 1개, PostgreSQL 2개). 클래스의 `readOnly = true`가 적용되고 PostgreSQL이 읽기 전용 트랜잭션의 잠금 조회를 거부하기 때문이다. 설계 때 "지워도 조용히 깨질 것"이라 예상한 것이 틀렸다. |

위 세 가지 중 하나(2-①)는 강의를 쓰기 위한 첫 실험을 **잘못 읽어서** 처음에는 "B가 실패했다"로 기록할 뻔했다. 실험 로그를 다시 보고 실제로는 반대(B 성공, A 실패)임을 확인했다. 숫자가 옳아도 해석이 틀릴 수 있다는 사례라 기록해 둔다.

### 추후 재검토가 필요하면 (선택)

- 가족 공유(F15)로 여러 사람이 같은 반려동물을 고치게 되면: 잠금은 줄을 세울 뿐이라 "내가 보던 화면이 낡았다"는 사실은 알려 주지 못한다. 이때 `@Version`과 `409 Conflict`를 검토한다.
- ~~등록 ↔ 탈퇴 경쟁(2-①)~~ **3회차에서 회원 행 잠금으로 해결했다.** 당시 기록: 12강의 해법 표를 따른다. 응답만 고치려면 `DataIntegrityViolationException`을 409로 바꾸는 전역 처리기(어느 제약인지 구분해야 한다)를 쓰고, 탈퇴 실패(순서 2)까지 없애려면 회원 행을 `delete`는 `FOR UPDATE`, `register`는 `FOR SHARE`로 잠근다. 후자는 설계만 했고 구현·검증하지 않았다.
- 쿼리 1개를 아끼려면: 수정의 잠금 조회를 `join fetch` + 잠금으로 바꿀 수 있다. PostgreSQL + Hibernate에서는 종 행이 잠기지 않음을 확인했지만, 바꾸기 전에 운영 DB와 같은 DB에서 `of p1_0`이 붙는지 확인하고 H2에서도 같은 SQL이 나오는지 본다.
- 서버를 여러 대로 늘리기 전에: `SpeciesInitializer`를 Flyway로 옮긴다(12강 4절).
- 2차의 사진 업로드처럼 한 번에 많이 저장하는 기능이 생기면: 해당 엔티티를 `SEQUENCE`로 만들고 쿼리 수 테스트를 둔다(13강).
- 소유권 메서드가 늘어나면: 소유권 메서드를 별도 빈으로 분리해 내부 호출 문제를 구조로 없앤다(14강). 이 경우 소유권 검사가 한 클래스에 모여 있다는 이점이 줄어드는 대가를 함께 따진다.
- CI에서 PostgreSQL로도 테스트하려면: Testcontainers 도입을 검토한다. 지금은 수동으로 한 번 확인했다.

## 1차 리뷰 반영 3회차 (PR #8)

상태: 확정 (2026-12-09)

### 문제 / 배경

PR #8의 세 번째 자동 리뷰(Gemini)를 코드와 대조했다. 코드로 반영할 항목은 다섯 개다.

| 리뷰 | 내용 | 코드 대조 결과 |
| --- | --- | --- |
| 1-① | 탈퇴와 반려동물 작업이 겹치면 데드락이 나고, 등록과 겹치면 외래키 위반(500)이 난다 | **데드락을 직접 재현했다**(아래). 외래키 위반은 2회차에서 이미 재현했다([12강](../lectures/03-pet-album/12-check-then-act-and-db-constraints.md) 2절). |
| 1-② | 잠금 대기 시간 제한이 없고, 잠금 실패 예외가 500이 된다 | 맞다. PostgreSQL 기본값은 무한 대기다. `GlobalExceptionHandler`에 잠금 예외 처리가 없다. |
| 2-② | `PetResponse.from`의 주석이 실제 동작과 다르다 | 맞다. 수정 경로는 species를 지연 로딩한다. `PetService.update`의 주석("조인하면 종 행까지 잠긴다")도 2회차 실험으로 틀린 것이 확인되었다. |
| 3-② | `speciesCode`를 정규화하지 않는다 | 맞다. PostgreSQL은 대소문자를 구분하므로 `"dog"`는 400 `SPECIES_NOT_FOUND`가 된다. |
| 4-② | 엔티티 생성자가 필수 연관관계의 null을 검사하지 않는다 | 맞다. `Pet`의 `member`, `species`와 `PetTrait`의 `pet`, `category`가 해당한다. |

**데드락 재현 (현재 코드).** 임시 테스트로 두 경로의 SQL 순서를 그대로 겹쳐 실행했다.

```text
A(탈퇴 리스너): 습관 삭제(습관 행 잠금) ──────────────▶ 반려동물 삭제 (B의 반려동물 잠금을 기다림)
B(반려동물 삭제):          반려동물 잠금(FOR UPDATE) ──▶ 습관 삭제 (A의 습관 잠금을 기다림)
```

| DB | 결과 |
| --- | --- |
| H2 | B 실패: `CannotAcquireLockException` ← `Transaction 2 has been chosen as a deadlock victim` (23ms) |
| PostgreSQL 17 | 한쪽 실패: `CannotAcquireLockException` ← `ERROR: deadlock detected` (약 1초 뒤 감지. PostgreSQL의 `deadlock_timeout` 기본값) |

두 DB 모두 DB가 데드락을 감지해 한쪽을 실패시켰고, 실패한 요청은 500이 된다. 데이터는 깨지지 않는다. 같은 회원이 탈퇴와 반려동물 삭제(또는 습관 교체)를 거의 동시에 보내야 생기므로 드물다. 하지만 2회차에서 보류한 등록↔탈퇴 경쟁과 **같은 해법(회원 행 잠금)**으로 함께 풀 수 있어서 이번에 반영한다.

**락 타임아웃 힌트 확인.** 리뷰가 제안한 `jakarta.persistence.lock.timeout` 힌트가 두 DB에서 실제로 동작하는지 확인했다(리뷰는 MySQL 기준이라 그대로 믿지 않았다).

| DB | Hibernate가 만든 SQL | 1초 힌트로 잠긴 행을 기다린 결과 |
| --- | --- | --- |
| H2 | `... for update wait 1` | 약 1초 뒤 `CannotAcquireLockException` |
| PostgreSQL 17 | `select current_setting('lock_timeout')` → `set local lock_timeout = 1000` → `... for no key update of m1_0` → 원래 값으로 되돌림 | 1015ms 뒤 `CannotAcquireLockException` ← `canceling statement due to lock timeout` |

데드락과 타임아웃 모두 스프링이 `CannotAcquireLockException`(`PessimisticLockingFailureException`의 하위 클래스)으로 바꿔 준다. 저장소(`@Repository`)를 거칠 때만 이렇게 바뀐다. `EntityManager`를 직접 쓰면 바뀌지 않는다(실험 중 확인).

**PostgreSQL의 잠금 강도.** 같은 실험에서 Hibernate는 `PESSIMISTIC_WRITE`를 `FOR NO KEY UPDATE`로, `PESSIMISTIC_READ`를 `FOR SHARE`로 보냈다. `FOR NO KEY UPDATE`는 외래키 검사가 거는 `FOR KEY SHARE`와 충돌하지 않는다. 그래서 탈퇴가 회원 행만 잠그면 등록의 반려동물 INSERT는 막히지 않는다. **등록도 회원 행을 명시적으로 잠가야** 둘이 줄을 선다.

### 검토한 대안

**1-① 데드락과 등록↔탈퇴 경쟁**

| 대안 | 데드락 | 등록↔탈퇴 | 단점 |
| --- | --- | --- | --- |
| 아무것도 안 함 | 500 | 500 (순서 따라 등록 또는 탈퇴 실패) | - |
| 잠금 예외·무결성 예외를 409로만 바꿈 | 409 | 409 | 요청이 여전히 실패한다. 탈퇴가 실패하는 경우가 남는다 |
| 모든 반려동물 쓰기 경로(수정·삭제·습관 교체·등록)가 회원 행을 먼저 잠금 | 해결 | 해결 | 회원 한 명의 모든 쓰기가 한 줄로 선다. 수정·삭제·습관 교체 세 경로를 더 바꿔야 한다 |
| **탈퇴와 등록만 회원 행을 잠그고, 탈퇴 리스너는 반려동물 행을 먼저 잠근 뒤 습관 → 반려동물 순으로 삭제 (선택)** | 해결 (잠금 순서가 모든 경로에서 회원 → 반려동물 → 습관) | 해결 | 탈퇴할 때 반려동물을 한 번 더 읽는다(잠금 조회 1회) |
| 탈퇴를 비동기·지연 삭제로 바꿈 (표시 후 배치 삭제) | 회피 | 회피 | 구조가 크게 바뀐다. "떠날 때 바로 지운다"는 원칙과 다르다 |

**등록의 회원 잠금 강도**

| 대안 | PostgreSQL SQL | 장단점 |
| --- | --- | --- |
| **`PESSIMISTIC_WRITE` (선택)** | `FOR NO KEY UPDATE` | 탈퇴와 같은 메서드 하나로 쓴다. 같은 회원의 등록 두 건도 서로 줄을 서지만, 한 사람이 동시에 두 마리를 등록하는 일은 드물고 대기는 짧다 |
| `PESSIMISTIC_READ` | `FOR SHARE` | 등록끼리는 동시에 진행된다. 메서드가 두 개가 되고, H2가 같은 의미로 동작하는지 따로 확인해야 한다 |

**1-② 락 타임아웃**

| 대안 | 범위 | 단점 |
| --- | --- | --- |
| **잠금 조회마다 `@QueryHints`로 3초 (선택)** | 비관적 락 조회 3개 | PostgreSQL에서 잠금 조회 1회마다 `lock_timeout` 조회·설정·복원 문장 3개가 더 나간다(실험에서 확인). 잠금 조회 말고 다른 대기(DELETE, 외래키 검사)에는 적용되지 않는다 |
| 연결 단위 `lock_timeout` (PostgreSQL 접속 옵션) | 모든 문장 | PostgreSQL 전용 설정이라 H2 테스트로 확인할 수 없다. 운영 설정에만 들어간다 |
| 전역 JPA 속성 `jakarta.persistence.lock.timeout` | 모든 비관적 락 | 코드에서 보이지 않는다. Hibernate 7에서의 동작을 확인하지 않았다 |
| 타임아웃 없음 (현재) | - | PostgreSQL은 잠금을 무한정 기다린다 |

이번 설계로 잠금 순서가 통일되면, 남는 긴 대기는 주로 잠금 조회 자리에서 생긴다. 그래서 잠금 조회에만 거는 방식으로 충분하다고 판단했다.

**잠금 실패의 응답 코드**

| 대안 | 의미 |
| --- | --- |
| **409 Conflict, 새 코드 `CONCURRENT_REQUEST` (선택)** | "같은 대상에 대한 다른 요청과 겹쳤다. 다시 시도하면 된다." 클라이언트가 code로 분기해 재시도할 수 있다 |
| 503 Service Unavailable | 서버 전체가 바쁘다는 뜻에 가깝다. 한 회원의 요청끼리 겹친 상황과 맞지 않는다 |
| 500 (현재) | 서버 버그처럼 보인다 |

`PessimisticLockingFailureException`만 잡는다. 낙관적 락 예외(`ObjectOptimisticLockingFailureException`)는 이 프로젝트에서 이제 나지 않아야 하는 예외라 일부러 잡지 않는다. 나면 500과 오류 로그로 드러나게 둔다.

**4-② null 검사의 응답**

| 값 | 어디서 오나 | 선택 |
| --- | --- | --- |
| `PetTrait.category` | 클라이언트 입력 (DTO `@NotNull`이 1차 방어) | **`DomainPreconditions.requireNonNull` → 400 `INVALID_INPUT`**. `name`, `content`와 같은 대우 |
| `Pet.member`, `Pet.species`, `PetTrait.pet` | 서버가 조회해서 넣는다 | **`Objects.requireNonNull` → `NullPointerException` → 500**. null이면 서버 버그다. 400으로 바꾸면 클라이언트 잘못처럼 보이고, `BusinessException`은 오류 로그를 남기지 않아 버그가 묻힌다 |

리뷰는 모두 400을 권했지만, 값의 출처에 따라 나눴다.

**3-② `speciesCode` 정규화**

| 대안 | 선택 여부 |
| --- | --- |
| **`Species.normalizeCode`: `strip()` + `toUpperCase(Locale.ROOT)` 후 조회 (선택)** | 종 코드 규칙이 종 엔티티에 모인다. `SpeciesInitializer`의 코드(`"DOG"`)는 이미 대문자다 |
| DB 조회를 대소문자 무시(`findByCodeIgnoreCase`) | 인덱스를 못 탈 수 있고, 공백은 여전히 못 거른다 |
| 그대로 둠 | 앱이 `GET /api/species`의 코드를 그대로 쓰면 문제없지만, 엉뚱한 400이 생기는 여지를 남긴다 |

### 선택한 방법과 이유

**1. 잠금 순서를 "회원 → 반려동물 → 습관"으로 통일 (1-①)**

- `MemberRepository.findByIdForUpdate`: `@Lock(PESSIMISTIC_WRITE)` + 타임아웃 힌트.
- `MemberService.getByIdForUpdate(id)`: `@Transactional(propagation = MANDATORY)`. `getOwnedPetForUpdate`와 같은 이유다. 트랜잭션 밖에서 부르면 잠금이 곧바로 풀린다.
- `MemberService.delete`: `getById` 대신 `getByIdForUpdate`로 회원 행을 먼저 잠근다.
- `PetService.register`: `memberService.getById` 대신 `memberService.getByIdForUpdate`. 탈퇴 중이면 탈퇴가 끝날 때까지 기다린다. 회원이 사라졌으면 `MEMBER_NOT_FOUND`(404)가 된다. PostgreSQL이 기다린 뒤 지워진 행을 결과에서 빼는지와 H2의 동작은 테스트로 확인한다.
- `PetService.onMemberDeleted`: 습관을 지우기 전에 이 회원의 반려동물 행을 id 순으로 먼저 잠근다(타임아웃 힌트). 설계안의 `findAllByMemberIdForUpdate`(엔티티 반환)는 구현 중 `lockIdsByMemberId`(id만 반환)로 바뀌었다(아래 "구현 중 달라진 점"). 그다음은 지금처럼 습관 → 반려동물 순으로 지운다. 반려동물 삭제·습관 교체(반려동물 → 습관)와 순서가 같아져 서로 반대로 기다릴 수 없다.
- 수정·삭제·습관 교체는 바꾸지 않는다. 이 경로들은 회원 행을 건드리지 않고 반려동물 → 습관 순서만 쓴다. 탈퇴가 먼저 잠갔으면 기다렸다가 404, 이 경로들이 먼저 잠갔으면 탈퇴가 기다렸다가 진행한다.
- 등록과 탈퇴는 회원 행에서 줄을 선다. 탈퇴가 먼저면 등록은 404를 받는다. 등록이 먼저면 탈퇴는 기다렸다가 방금 생긴 반려동물까지 지운다. 2회차에서 본 두 순서의 500이 모두 사라진다.
- 일괄 삭제 쿼리(`deleteAllByMemberId`)는 그대로 둔다. 회원 행을 잠갔으므로 탈퇴 도중 이 회원의 반려동물이 새로 생길 수 없다. 그래서 "잠근 반려동물"과 "회원 id로 지우는 반려동물"이 같다. 리뷰 2-①(`IN` 서브쿼리)은 MySQL 실행 계획에 대한 우려라 반영하지 않는다.

잠금 순서를 정리하면 다음과 같다.

| 경로 | 회원 | 반려동물 | 습관 |
| --- | --- | --- | --- |
| 탈퇴 | ① 잠금 | ② 잠금 → ④ 삭제 | ③ 삭제 |
| 등록 | ① 잠금 | ② INSERT | - |
| 반려동물 삭제 | - | ① 잠금 → ③ 삭제 | ② 삭제 |
| 습관 교체 | - | ① 잠금 | ② 삭제 → INSERT |
| 반려동물 수정 | - | ① 잠금 → UPDATE | - |

모든 경로가 표의 왼쪽에서 오른쪽으로만 잠근다. 오른쪽을 쥔 채 왼쪽을 기다리는 경로가 없으므로 순환 대기(데드락)가 생기지 않는다.

**2. 잠금 조회 3개에 3초 타임아웃, 잠금 실패는 409 (1-②)**

- 대상은 `PetRepository.findByIdAndMemberIdForUpdate`, `PetRepository.lockIdsByMemberId`, `MemberRepository.findByIdForUpdate`다.
- 값은 공통 상수 하나로 둔다. 어노테이션 값은 컴파일 시점 상수 문자열이어야 하므로 `global`에 `LockTimeouts.DEFAULT_MILLIS = "3000"`을 둔다.
- 3초로 정한 이유: 잠금을 쥐는 작업(수정, 삭제, 습관 교체, 탈퇴)은 모두 짧다. 3초를 기다려도 못 얻으면 비정상으로 보고 끊는 편이 요청 스레드와 커넥션을 지킨다.
- `ErrorCode.CONCURRENT_REQUEST(409, "다른 요청을 처리하고 있습니다. 잠시 후 다시 시도해 주세요.")`를 추가한다.
- `GlobalExceptionHandler`가 `PessimisticLockingFailureException`을 이 코드로 응답하고 경고 로그(warn)를 남긴다. 데드락과 타임아웃 모두 여기에 해당한다.

**3. 주석 정정 (2-②)**

`PetResponse.from`: "species는 이미 로딩되어 있거나, 트랜잭션 안이라 지연 로딩할 수 있어야 한다." `PetService.update`: 2회차 실험 결과대로 고친다(조인해도 PostgreSQL + Hibernate에서는 종 행이 잠기지 않지만, 이식성과 단순함을 위해 조인하지 않는다).

**4. `speciesCode` 정규화 (3-②)**

`Species.normalizeCode(String)`을 두고 `register`가 조회 전에 쓴다. `" dog "`도 `DOG`로 등록된다.

**5. 필수 연관관계 null 검사 (4-②)**

`DomainPreconditions.requireNonNull(value, field)`를 추가한다. null이면 400 `INVALID_INPUT`과 "field는 비어 있을 수 없습니다."를 던진다. `PetTrait.category`에 쓴다. 서버가 넣는 `member`, `species`, `pet`은 `Objects.requireNonNull(value, "member")`로 검사한다.

**반영하지 않는 항목**

| 리뷰 | 이유 |
| --- | --- |
| 2-① `IN` 서브쿼리 | MySQL 실행 계획 우려. PostgreSQL에서는 문제가 없고, 회원당 반려동물은 소수다. |
| 2-③ 전각 공백이 잠금 뒤에 걸린다 | 사실이 아니다. `@NotBlank`는 `isBlank()`로 전각 공백을 거르고, 테스트(`PetApiTest`)가 증명한다(10강). |
| 3-① `birthDate`, `adoptedDate`를 지울 수 없다 | 맞는 지적이지만 기능 요구사항이다. 장애나 보안 문제가 아니다. 별도 작업으로 다룬다(아래 "추후 재검토"). |
| 3-③ 메시지 조사("name는"), 영문 필드명 | 클라이언트가 분기하는 기준은 `code`다. 메시지 문구 정비는 응답 메시지 전반을 함께 볼 때 한다. |
| 4-① `PetService`와 `PetTraitService`의 책임 경계 | 지금은 순환이 없다. 이벤트를 나누면 리스너 순서(`@Order`)까지 관리해야 해서 더 복잡해진다. 14강 재검토 항목(소유권 메서드 분리)과 함께 2차에서 본다. |

### 테스트 계획

새 테스트 `MemberWithdrawalConcurrencyTest`를 둔다. latch로 순서를 강제하는 기존 방식(09강, 08강)을 따른다. 모든 테스트는 **수정 전 코드에서 실패하는지 먼저 확인**한다.

- [x] 탈퇴가 커밋 직전에 멈춘 사이 등록하면, 등록은 기다렸다가 `MEMBER_NOT_FOUND`를 받고 탈퇴는 성공한다. 남은 회원 0, 반려동물 0. (수정 전: 등록 성공, 탈퇴 실패)
- [x] 등록이 커밋 직전에 멈춘 사이 탈퇴하면, 탈퇴는 기다렸다가 성공하고 방금 등록된 반려동물까지 지운다. 남은 회원 0, 반려동물 0. (수정 전: 탈퇴 실패)
- [x] 반려동물 삭제가 반려동물을 잠근 사이 탈퇴하면, 탈퇴는 습관을 건드리기 전에 기다린다. 삭제가 끝나면 탈퇴도 성공한다(데드락 없음). (수정 전: 데드락으로 한쪽 실패)
- [x] 다른 요청이 반려동물을 3초 넘게 잠그고 있으면, 수정 요청은 409 `CONCURRENT_REQUEST`를 받는다(`MockMvc`, 약 3초 소요).
- [x] `" dog "`로 등록하면 201이고 `speciesCode`는 `DOG`다.
- [x] `PetTrait`의 category가 null이면 `INVALID_INPUT`이다. `Pet`의 member나 species가 null이면 `NullPointerException`이다(`PetTest`).
- [x] `DomainPreconditions.requireNonNull` 단위 테스트.
- [x] 전체 테스트를 H2와 PostgreSQL 17에서 모두 실행한다. 기존 동시성 테스트(대기 500ms)는 3초 타임아웃 안에서 끝나야 한다.

### 강의 문서

- 새 강의 15강: 데드락과 잠금 순서, 락 타임아웃, 잠금 실패의 응답. 2차 강의는 16강부터로 미룬다.
- 고칠 강의: 12강(등록↔탈퇴를 "고치지 않음"에서 "회원 잠금으로 해결"로), 09강(잠금 대상과 타임아웃), 14강(4절 표에 `getByIdForUpdate` 추가), 05강(탈퇴 리스너의 잠금), 08강(테스트 표), README.

### 구현 중 달라진 점과 발견한 것

- **탈퇴 리스너의 잠금 조회를 엔티티가 아니라 id로 바꿨다.** 설계안대로 `List<Pet> findAllByMemberIdForUpdate`를 쓰자 탈퇴 테스트가 모두 `TransientPropertyValueException`으로 실패했다. 잠금 조회가 반려동물 엔티티를 영속성 컨텍스트에 올린 상태에서, 일괄 삭제는 DB 행만 지우고 엔티티는 남긴다. 그러면 커밋 직전 flush 때 Hibernate가 "관리 중인 반려동물이 삭제 예정인 회원을 가리킨다"며 거부한다. `PetTraitRepository` 주석이 경고하던 함정(일괄 삭제 전에 엔티티를 읽어 두지 않는다)을 잠금 조회에서 놓쳤다. `select p.id ...`로 바꾸자 해결되었다. id만 고르는 조회에도 잠금 절이 붙는 것을 확인했다(H2 `... order by p1_0.id for update wait 3`, PostgreSQL `... for no key update of p1_0`). `detach`나 `@Modifying(clearAutomatically = true)`도 검토했다. 후자는 회원 엔티티까지 영속성 컨텍스트에서 내려 버려서 택하지 않았다.
- **`Species` 생성자도 코드를 정규화한다.** 설계안은 `register`가 조회 전에 `Species.normalizeCode`를 쓰는 것만 적었다. 저장되는 코드와 조회하는 코드가 같은 규칙을 따르도록 생성자에도 같은 정규화를 넣었다. `SpeciesInitializer`의 코드는 이미 대문자라 동작은 바뀌지 않는다.
- **`PetTest`가 회원 자리에 `null`을 넣고 있었다.** 새 null 검사로 단위 테스트 8곳이 깨질 상황이었다. 테스트용 회원 객체(`OWNER`)를 만들어 넣었다. 단위 테스트가 엔티티의 필수 값을 비워 둔 채 통과하던 것이 이번에 드러났다.
- **"수정 전 코드에서 실패하는지"와 "하나씩 되돌려 보기"를 H2에서 확인했다.**

| 되돌린 것 | 실패한 테스트 (H2) |
| --- | --- |
| 원래 코드 전체 | 4개 모두. 데드락 테스트는 실제 데드락(`deadlock victim`)으로, 409 테스트는 500으로 실패 |
| 탈퇴 리스너의 반려동물 잠금만 | 데드락 테스트 |
| 등록의 회원 잠금만 | 등록↔탈퇴 두 테스트 |
| 탈퇴의 회원 잠금만 | 등록↔탈퇴 두 테스트 |
| 반려동물 잠금 조회의 타임아웃 힌트만 | 409 테스트. H2 기본 대기 한도(약 2초)로 2,033ms 만에 409가 와서 "2.5초 이상" 검사에 걸렸다 |

- **기다린 뒤 지워진 회원은 두 DB 모두 빈 결과를 돌려주었다.** 등록이 회원 잠금을 기다리는 동안 탈퇴가 커밋되면, 깨어난 `SELECT ... FOR UPDATE`가 빈 결과를 돌려주어 `MEMBER_NOT_FOUND`가 된다. H2와 PostgreSQL 모두 같았다(테스트로 확인).

### 검증

- 테스트 71개 통과 (직전 62개 + 신규 9개: `MemberWithdrawalConcurrencyTest` 4, `PetTest` 3, `PetApiTest` 1, `DomainPreconditionsTest` 1)
- H2와 PostgreSQL 17 모두에서 전체 통과 (임시 컨테이너)
- 수정 전 실패와 하나씩 되돌리기는 H2에서만 확인했다. 타임아웃 힌트를 뺀 409 테스트를 PostgreSQL에서 돌리면 끝나지 않고 기다릴 것으로 보지만(기본값이 무한 대기), 돌려 보지는 않았다.

### 고려한 제약 사항

- PostgreSQL에서 잠금 조회 1회마다 `lock_timeout`을 조회·설정·복원하는 SQL 3개가 더 나간다. 잠금 조회는 쓰기 요청에서 한 번씩만 쓰인다.
- 타임아웃은 잠금 조회에만 걸린다. DELETE나 외래키 검사의 대기는 여전히 PostgreSQL 기본값(무한)을 따른다. 잠금 순서를 통일했으므로 기다림은 대부분 각 경로의 첫 잠금 조회에서 생긴다고 판단했다.
- `MemberWithdrawalConcurrencyTest`의 데드락 테스트는 `PetService.delete`의 본문을 테스트 안에 풀어 썼다(잠근 직후에 멈추기 위해서다). 서비스 본문이 바뀌면 테스트도 맞춰야 한다.
- 409 테스트는 3초 타임아웃을 실제로 기다리므로 테스트 시간이 약 3초 늘었다.
- 2회차에서 `FOR SHARE`로 적었던 등록의 회원 잠금은 `PESSIMISTIC_WRITE`(PostgreSQL `FOR NO KEY UPDATE`)로 구현했다. 같은 회원의 등록 두 건도 서로 줄을 선다.
- 강의 문서: 15강을 새로 쓰고, 05강(탈퇴 코드와 잠금 순서), 08강(테스트 표), 09강(함정 4·5번: 타임아웃과 "하나만 잠그므로 데드락이 없다"는 틀린 문장 정정), 10강(null 검사), 12강(등록↔탈퇴를 "해결"로), 14강(4절 표), README를 고쳤다. 2차 강의는 16강부터 시작한다.

### 추후 재검토가 필요하면 (선택)

- 2차에서 사진·앨범이 생기면: 잠금 순서 표(회원 → 반려동물 → 습관)에 새 테이블을 넣고, 모든 경로가 그 순서를 지키는지 확인한다(15강 2절).
- 잠금 실패(409)가 운영에서 자주 보이면: 경고 로그의 원인(데드락인지 타임아웃인지)을 보고 잠금 순서나 잠금을 쥐는 시간을 점검한다. 3초 값도 그때 조정한다.
- 잠금 조회 외의 대기까지 한도를 두려면: PostgreSQL 연결 옵션 `lock_timeout`을 검토한다(H2 테스트로는 확인할 수 없다).
- 리뷰 3-①(생일·입양일을 지울 수 없음)은 기능 요구사항으로 따로 다룬다. `clearPassedDate`와 같은 방식과 `JsonNullable` 방식을 비교한다.

## 1차 리뷰 반영 4회차 (PR #8)

상태: 확정 (2026-12-09)

### 문제 / 배경

4번째 Gemini 리뷰 중 이번에 반영하기로 한 것은 세 가지다. 나머지(4번 항목)는 지금 하지 않고 시점을 적어 둔다.

| 번호 | 내용 | 결정 |
| --- | --- | --- |
| 3-① | 이름·품종에 줄바꿈·탭 같은 제어 문자가 들어갈 수 있다. 화면 깨짐, 로그 위조, 나중에 대화 프롬프트(7단계)에 넣을 때 문장 구조 오염 위험 | 반영 |
| 2-② | `Pet`의 `today`가 null이면 `NullPointerException`이 어디서 났는지 알기 어렵다 | 반영(같이 진행하기로 함) |
| 2-③ | `BusinessException(ErrorCode, String)`에 null·빈 메시지가 오면 응답 `message`가 비는 문제 | 반영(같이 진행하기로 함) |
| 3-①(가) | `@Size`가 앞뒤 공백을 떼기 전 길이를 센다 | 바꾸지 않음. 의도된 동작(10강에 기록) |

### 검토한 대안 (3-①)

| 안 | 내용 | 평가 |
| --- | --- | --- |
| A | DTO `@Pattern`만 | 다른 경로(서비스, 테스트)에서 뚫린다. 1차 방어선일 뿐 |
| B | 엔티티 검사만 | 요청이 서비스까지 가서야 거절된다. 기존 길이 검증처럼 두 겹이 일관적 |
| **C** | **DTO `@Pattern` + `DomainPreconditions.requireNoControlChars`** | **채택. 길이 검증과 같은 2중 구조** |
| 문자 범위 1 | `\p{Cntrl}`(ASCII 제어 문자만) | `\u0085`(NEL) 같은 C1 제어 문자를 놓친다 |
| **문자 범위 2** | **`\p{Cc}`(Unicode 제어 문자 전체) / `Character.isISOControl`** | **채택. 줄바꿈·탭·`\0`·C1 모두 포함** |
| 문자 범위 3 | `\p{javaWhitespace}`까지 금지 | 이름 속 보통 공백("코코 두번째")과 전각 공백이 막힌다. 과하다 |

### 선택한 방법과 이유

- 금지 대상은 **제어 문자(Unicode `Cc`)** 뿐이다. 이름 중간의 일반 공백은 허용한다. 제로폭 문자(`\u200B` 등)는 `Cc`가 아니라 막지 않는다. 필요해지면 그때 `Cf`(서식 문자)를 검토한다.
- 대상은 이름(`name`)과 품종(`breed`). 검사는 **떼기 전 원본**에 한다. "코코\n"처럼 끝에 붙은 줄바꿈도 거절해서 DTO와 엔티티의 판단을 같게 한다.
- 습관 내용(`PetTrait.content`, 200자)은 이번에 바꾸지 않는다. 여러 줄이 정당할 수 있어 7단계 프롬프트 설계 때 정한다.
- DTO: `PetCreateRequest.name/breed`, `PetUpdateRequest.name/breed`에 `@Pattern(regexp = "[^\\p{Cc}]*", message = "...에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")`. 부정 문자 클래스라 `(?s)`가 필요 없다. `PetUpdateRequest.name`에는 기존 공백 패턴과 함께 두 개가 된다(`@Pattern`은 반복 가능).
- 엔티티: `DomainPreconditions.requireNoControlChars(value, field)` → 400 INVALID_INPUT. `normalizeName`·`normalizeBreed`가 호출한다. null은 통과(필수 여부는 `requireText`가 본다).
- 2-②: `Pet.validateDates` 첫 줄에 `Objects.requireNonNull(today, "today")`. `today`는 서버가 넣는 값이라 null이면 서버 버그이므로 400이 아니라 500이 되게 한다(회원·종과 같은 원칙).
- 2-③: `BusinessException(ErrorCode, String)`은 메시지가 null이거나 공백뿐이면 `errorCode.getMessage()`를 쓴다.

### 테스트 계획

수정 전에 실패하는 것을 확인한 뒤 고친다.

- `DomainPreconditionsTest`: `requireNoControlChars` — `\n`, `\t`, `\r`, `\u0000`, `\u0085` 거부 / 일반 공백·전각 공백·한글·이모지·null 통과.
- `PetTest`: 이름·품종에 제어 문자 → 400, 중간 공백 통과, `today` null → `NullPointerException`(생성자·수정 둘 다).
- `PetApiTest`: 등록·수정에서 이름·품종에 `\n`·`\t` → 400 INVALID_INPUT.
- `BusinessExceptionTest`(신규): null·빈·공백 메시지 → 기본 메시지, 정상 메시지는 그대로.
- 전체 테스트를 H2와 PostgreSQL 17 양쪽에서 실행.

### 강의 문서

10강(검증과 공백: 제어 문자 절 추가, 시도한 범위 3가지 비교), 03강(`(?s)` 설명에 이번 패턴과의 차이), 08강(테스트 수), README.

### 구현 중 달라진 점과 발견한 것

- 설계안대로 구현했다. 정규식은 DTO 세 곳에 적지 않고 `Pet.NO_CONTROL_CHARS` 상수 하나로 모았다(길이 상수와 같은 이유: 한쪽만 고쳐 어긋나는 것을 막는다).
- 엔티티 검사는 `Character.isISOControl`을 쓴다. 정규식 `\p{Cc}`와 같은 범위(0x00~0x1F, 0x7F~0x9F)다.
- 테스트 4개 파일에 8개를 추가했다(`DomainPreconditionsTest` 2, `PetTest` 2, `PetApiTest` 2, `BusinessExceptionTest` 2). 수정 전에는 `requireNoControlChars`가 없어 컴파일부터 실패했고, 메서드만 먼저 추가한 상태에서는 나머지 4개 테스트(`PetApiTest` 1, `PetTest` 2, `BusinessExceptionTest` 1)가 실패하는 것을 확인했다.
- 강의 문서: 10강에 "제어 문자도 막는다"와 "같이 고친 두 가지" 절, 직접 해 보기 0번을 추가했다. 03강(`(?s)`와의 차이), 08강(테스트 수), README도 고쳤다.

### 검증

- 전체 79개 테스트(3회차 71개 + 8개)가 H2와 PostgreSQL 17 모두에서 통과했다.

### 고려한 제약 사항

- 이미 저장된 데이터는 없다(개발 단계). 기존 값에 제어 문자가 있어도 수정 요청이 아닌 한 영향이 없다.
- 응답 `message`는 한글 고정 문구를 쓴다. 입력값을 메시지에 되돌려 넣지 않는다(로그·응답 오염 방지).

### 추후 재검토가 필요하면 (선택) — 4번 항목 기록

나중에 해당 작업이 시작될 때 먼저 꺼내 알려 줄 항목이다.

| 항목 | 지금 안 하는 이유 | 이런 작업을 시작할 때 다시 꺼낸다 |
| --- | --- | --- |
| 4-① `Species` 생성자에 `DomainPreconditions`(`requireText`, `requireMaxLength`) 적용 | 종은 SQL로만 넣는 시드 데이터라 외부 입력이 없다 | 관리자 API로 종을 추가·수정하게 될 때, 또는 종 데이터를 Flyway 마이그레이션으로 옮길 때 |
| 4-② 생일·입양일을 지우는 방법(`clearBirthDate`/`clearAdoptedDate` 또는 `JsonNullable`) | 지금 요구사항에 "날짜 초기화"가 없다. 3회차에 `passedDate`만 `clearPassedDate`로 처리 | 프로필 수정 화면에서 날짜를 비우는 기능이 요구될 때(프런트 작업 시작 시 확인) |
| 4-③ 습관(`PetTrait`)에서 같은 (category, content) 중복 허용 여부 | 중복이 해롭지 않고 개수 상한(30개)이 있다 | 7단계에서 습관을 대화 프롬프트로 조립할 때(토큰 비용·중복 문장 문제). 이때 content 줄바꿈 허용도 함께 정한다 |

## 1차 리뷰 반영 5회차 (PR #8)

상태: 확정 (2026-12-10)

### 문제 / 배경

5번째 Gemini 리뷰를 항목별로 코드와 대조했다. 꼭 고쳐야 하는 것은 없고, 아래 둘만 반영한다.

| 번호 | 내용 | 결정 |
| --- | --- | --- |
| 3-① | `Pet.update`가 날짜 검증 전에 이름·품종을 먼저 대입한다. 검증 실패 시 예외는 나지만 객체는 반쯤 바뀐 채 남는다 | 반영 |
| 3-④ | `MemberService.delete`가 같은 클래스의 `getByIdForUpdate`를 불러 `MANDATORY` 검사가 생략된다 | 반영(작은 정리) |
| 3-② | `PetTrait.content` 제어 문자 금지 | 안 함. 7단계에서 결정. 절충안만 아래에 기록 |
| 1-①, 1-② | PostgreSQL이 락 타임아웃을 무시한다 / 스칼라 조회에 `@Lock`은 안 된다 | 사실이 아니거나 이미 검증됨. 고치지 않음 |
| 2-①, 2-② | 삭제에 `petIds` 전달·`clearAutomatically` / 수정 시 `Species` 추가 SELECT | 선택 사항이거나 이미 의도로 기록됨. 고치지 않음 |
| 3-③, 4번 | `@Size` 공백 전 길이 / 인증 null, 날짜 지우기, `Species` 검증 | 의도된 동작이거나 이미 기록됨 |

### 검토한 대안

3-① (수정 전 검증)

| 안 | 내용 | 평가 |
| --- | --- | --- |
| 현상 유지 | 롤백에 기대고 주석으로 설명 | 운영 피해는 없지만 단위 테스트·예외를 잡는 호출자에게 반쯤 바뀐 객체가 남는다 |
| 복사본에 적용 후 교체 | 임시 `Pet`을 만들어 검증 | 연관관계(회원, 종)까지 복사해야 해서 과하다 |
| **지역 변수에 계산 → 검증 → 한 번에 대입** | 리뷰 제안. `validateDates`가 값을 인자로 받는다 | **채택. 엔티티 상태를 건드리기 전에 모든 검증을 끝낸다** |

3-④ (자기 호출)

| 안 | 내용 | 평가 |
| --- | --- | --- |
| 현상 유지 | `this.getByIdForUpdate` + "MANDATORY 생략" 주석 | 동작은 정상이나 읽는 사람이 오해한다 |
| **`delete`가 리포지토리를 직접 호출** | `memberRepository.findByIdForUpdate(id).orElseThrow(...)` | **채택. 프록시 우회가 아예 없어지고 주석이 필요 없다.** 중복은 한 줄 |
| 별도 빈으로 분리 | 외부용 잠금 조회를 다른 클래스로 | 한 메서드 때문에 클래스를 늘리는 것은 과하다 |

### 선택한 방법과 이유

- **3-①**: `Pet.update`에서 `nextName`, `nextBreed`, `nextBirthDate`, `nextAdoptedDate`, `nextPassedDate`를 먼저 계산한다. 이름·품종 정리가 던지는 예외는 지금과 같은 순서로 먼저 나온다. 그다음 `validateDates(nextBirthDate, nextAdoptedDate, nextPassedDate, today)`를 부르고, 모두 통과하면 필드에 대입한다(`passedDate`는 상태와 함께 바뀌는 `changePassedDate`를 그대로 쓴다). `validateDates`와 `requireNotFuture`는 인스턴스 상태를 보지 않는 `static` 메서드가 된다. 생성자도 같은 `validateDates`를 쓰되 대입 전에 부른다. `today` null 검사(4회차)는 그대로 유지한다.
- **3-④**: `MemberService.delete`가 `memberRepository.findByIdForUpdate`를 직접 부른다. `getByIdForUpdate`의 "같은 클래스의 delete가 부를 때는 검사가 생략된다" 주석을 지운다. 잠금 순서(회원 → 반려동물 → 습관)와 탈퇴 동작은 달라지지 않는다. 단 `delete`의 `@Transactional`이 이제 `MANDATORY` 검사를 대신 맡을 일이 없으므로, 14강의 "자기 호출" 사례 설명을 이 변경에 맞춘다(자기 호출 사례를 설명하던 코드가 사라지므로 설명을 `getByIdForUpdate`를 외부에서 부르는 경우 중심으로 고친다).

### 테스트 계획

- `PetTest`: 이름·품종을 정상 값으로 바꾸면서 날짜를 위반(미래 생일, 입양일 < 생일)하는 `update`가 400을 내고, **이름·품종·날짜·상태가 모두 호출 전 그대로**임을 확인. 수정 전에는 이름이 바뀌어 실패해야 한다.
- 기존 `MemberWithdrawalConcurrencyTest` 4개와 `PetApiTest`가 3-④ 회귀를 막는다. 리팩터링 후에도 모두 통과해야 한다.
- 전체 테스트를 H2와 PostgreSQL 17에서 실행한다.

### 강의 문서

03강(`Pet.update`의 순서 설명), 10강(엔티티가 부분 상태로 남지 않는다는 원칙), 14강(자기 호출 사례), 05강·15강(탈퇴 코드 인용), 08강(테스트 수), README를 코드에 맞춰 고친다.

### 구현 중 달라진 점과 발견한 것

- 설계안대로 구현했다. 생성자도 같은 `static validateDates`를 대입 전에 부른다.
- 테스트 1개를 추가했다(`PetTest.수정이_검증에_실패하면_객체는_하나도_바뀌지_않는다`). 수정 전에는 이 테스트가 실패했다(이름이 먼저 바뀜). 날짜 위반 3가지와 품종 위반 1가지를 한 테스트에서 확인한다.
- 3-④는 `MemberService.getByIdForUpdate`의 Javadoc도 고쳤다. `delete`가 이 메서드를 부르지 않는 이유를 적었다. 14강의 자기 호출 표에서 `MemberService.delete`의 행은 "리팩터링으로 사라진 호출"로 바꾸고, 05강·15강의 `delete` 코드 인용도 새 코드로 맞췄다.
- 강의 문서: 03강(`update` 코드와 "실패하면 반쯤 바뀐 상태가 남지 않나?" 절 재작성), 10강(실패한 엔티티는 바뀌지 않는다), 14강, 05강, 15강, 08강(테스트 수)을 고쳤다.

### 검증

- 전체 80개 테스트(4회차 79개 + 1개)가 H2와 PostgreSQL 17 모두에서 통과했다.

### 고려한 제약 사항

- 5회차는 동작을 바꾸지 않는 정리다. 응답, 오류 코드, 오류 메시지는 그대로다.
- 3-②의 절충안(줄바꿈은 허용하고 널·탭 같은 나머지 제어 문자만 막기)은 7단계에서 습관 내용 정책을 정할 때 후보로 쓴다. 지금은 코드를 바꾸지 않는다.

### 추후 재검토가 필요하면 (선택)

- 7단계에서 습관을 프롬프트로 조립할 때: 4회차 표의 4-③과 함께 `PetTrait.content`의 제어 문자 정책(전부 금지 / 줄바꿈만 허용)을 정한다.

## 1차 리뷰 반영 6회차 (PR #8)

상태: 확정 — 코드 변경 없음 (2026-12-10)

### 문제 / 배경

6번째 Gemini 리뷰를 항목별로 코드와 대조했다. 꼭 고칠 것이 없었다. 같은 지적이 반복되므로 판정 근거를 한곳에 모아 둔다. 다음에 같은 주장이 와도 이 표로 답한다.

### 판정과 근거

| 리뷰 항목 | 판정 | 근거 (다시 확인하는 법) |
| --- | --- | --- |
| 1-① PostgreSQL에서 락 타임아웃이 무시된다 (4·5·6회차 반복) | 사실 아님 | Hibernate는 양수 값을 PostgreSQL에서 `set local lock_timeout`으로 바꾼다(SQL 로그로 확인). `MemberWithdrawalConcurrencyTest`의 "3초 넘게 대기 → 409"가 PostgreSQL 17에서 통과하고 대기는 약 1초에서 끊긴다. 15강 |
| 1-② 수정 경로의 `Species` 추가 쿼리 | 의도한 구조 | 조인하면 락이 `species`까지 넓어질 수 있어 SELECT 한 번을 감수했다. `PetService.update` 주석, 09강 |
| 1-③ `IDENTITY`라 습관 30건이 개별 INSERT | 알고 있음, 보류 | PostgreSQL 기준 30→30(IDENTITY) vs 30→3(SEQUENCE)을 측정했다. 12강. 트래픽이 늘어 실측으로 문제가 보이면 SEQUENCE 전환 |
| 1-④ 스칼라 `@Lock`, 빈 `petIds`, `clearAutomatically` | 사실 아니거나 이미 검증 | `lockIdsByMemberId`는 "삭제가 잠근 사이 탈퇴" 테스트가 락 작동을 보증한다. 리스너는 `IN :petIds`가 아니라 `memberId` 서브쿼리라 빈 목록 문제가 없다. `clearAutomatically`는 회원까지 준영속으로 만들어 쓰지 않는다(15강) |
| 2-① 리스너가 `AFTER_COMMIT`이면 외래키 위반 | 이미 막혀 있음 | `onMemberDeleted`가 `@Transactional(propagation = MANDATORY)`다. 14강 |
| 2-② `@NotBlank`가 전각 공백을 통과시킨다 | 사실 아님 | 현재 Hibernate Validator의 `@NotBlank`는 `isBlank()`를 쓴다. `PetApiTest`의 전각 공백 등록·습관 테스트가 응답이 `"필드: ..."`(검증 단계) 모양임을 확인한다. 10강 |
| 2-③ 생일·입양일을 지울 수 없다 | 기록됨 | 4회차 표의 4-② |
| 3-① `PetTrait.content` 제어 문자 | 7단계에서 결정 → **7회차에 반영으로 바뀜**(널 문자 500 재현) | 4·5회차와 같다. 여러 줄이 정당할 수 있다 |
| 3-② 오류 메시지의 "name는" 조사, 영문 필드명 | 미반영(선택) | 메시지 문자열을 확인하는 테스트가 여럿이다. 프런트의 오류 표시 방식이 정해질 때 필드명 → 한글 이름 매핑과 함께 정한다 |
| 4-① `@AuthenticationPrincipal Long` 추상화 | 범위 밖 | 2단계 인증 코드의 취향. 인증 코드를 손볼 때 함께 본다 |
| 4-② `@NoControlChars` 커스텀 어노테이션 | 취향 | 정규식은 `Pet.NO_CONTROL_CHARS` 한 곳이다. 쓰는 곳이 늘면 그때 만든다 |

### 선택한 방법과 이유

코드는 바꾸지 않는다. 리뷰도 `Pet.update`의 "검증 후 대입"을 좋게 평가했고, 새로 나온 항목은 취향이거나 이미 판단한 항목의 반복이다. 근거 없이 코드를 바꾸면 검증된 동작(락 타임아웃, 잠금 순서)을 흔들 위험이 더 크다.

### 추후 재검토가 필요하면 (선택)

- 프런트의 오류 표시 방식을 정할 때: 3-②(메시지 형식, 필드명 한글화)를 함께 정한다.
- 인증 코드를 손볼 때: 4-①(`@CurrentMemberId` 등)을 본다.
- 7단계 프롬프트 설계 때: 3-①과 4회차 표의 4-③을 함께 정한다.

## 1차 리뷰 반영 7회차 (PR #8)

상태: 확정 (2026-12-10)

### 문제 / 배경

7번째 Gemini 리뷰 중 새로 나온 지적만 반영한다. 락 타임아웃, 스칼라 `@Lock`, `flushAutomatically`, `Species` 추가 SELECT, `@Size` 공백 길이 등 반복 항목은 6회차 판정 표대로 고치지 않는다(`flushAutomatically`는 Hibernate가 벌크 DELETE 전에 대상 테이블의 대기 변경을 자동 flush하고 앞선 변경도 없어 불필요하다고 판단했다).

| 번호 | 내용 | 결정 |
| --- | --- | --- |
| 4-① | `PetTrait.content`에 널 문자(`\u0000`)가 들어오면 PostgreSQL이 `invalid byte sequence ... 0x00`으로 500을 낸다(H2는 통과할 수 있다) | 반영 |
| 4-② | `PetCreateRequest.speciesCode`에 길이 제한이 없다 | 반영(값싼 개선) |
| 6-④ | 날짜 하한선 | 기록만. 몇 년으로 둘지는 기획 결정 |
| 6-①, 6-③ | `UpdateSpec` 레코드, `optionalText` 공통화 | 지금은 불필요. 쓰는 곳이 하나다 |

### 검토한 대안 (4-①)

| 안 | 내용 | 평가 |
| --- | --- | --- |
| A | 습관 내용도 이름과 같이 제어 문자 전부 금지(`Pet.NO_CONTROL_CHARS` 재사용) | 가장 단순하다. 습관은 "한 줄"이라 줄바꿈이 필요한 사용처가 없다. **나중에 허용 범위를 넓히는 것은 기존 데이터를 깨지 않지만, 좁히는 것은 이미 저장된 값과 충돌한다** |
| B | 줄바꿈(`\n`)만 허용하고 나머지 제어 문자 금지 | 7단계에서 여러 줄이 필요해질 경우를 미리 열어 둔다. 하지만 필요하다는 근거가 아직 없고, 열어 둔 줄바꿈은 프롬프트 구분자 위조 위험을 그대로 남긴다 |
| C | 널 문자만 금지 | 500은 막지만 탭·`\r` 등 다른 제어 문자는 열려 있다 |

### 선택한 방법과 이유

- **A를 채택한다.** 앞선 회차에서 "줄바꿈만 허용하는 절충"을 후보로 적었지만, 넓히는 쪽은 안전하고 좁히는 쪽은 위험하다는 점이 더 무겁다. 7단계에서 여러 줄이 정말 필요해지면 그때 `PetTrait`만 완화한다. 그 판단은 4회차 표의 4-③과 함께 남겨 둔다.
- DTO: `PetTraitsRequest.Item.content`에 `@Pattern(regexp = Pet.NO_CONTROL_CHARS, message = "내용에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")`. 엔티티: `PetTrait` 생성자에 `DomainPreconditions.requireNoControlChars(content, "content")`.
- 4-②: `Species`에 `CODE_MAX_LENGTH = 20` 상수를 두고(컬럼 길이와 같은 값) `Species`의 `@Column(length)`와 `PetCreateRequest.speciesCode`의 `@Size(max = ...)`가 함께 쓴다. 숫자를 한 곳에 두는 기존 원칙(10강)과 같다.
- 6-④는 의사결정 기록의 "추후 재검토"에 후보로 적는다: 날짜 하한선(기획 결정), PostgreSQL `DATE` 하한(기원전 4713년)을 넘는 값은 500이 날 수 있다.

### 테스트 계획

수정 전에 실패하는 것을 먼저 확인한다.

- `PetTraitServiceTest` 또는 `PetTest`: 습관 내용에 `\n`, `\t`, `\u0000` → 400 `INVALID_INPUT`, 일반 공백·한글·이모지 통과.
- `PetApiTest`: 습관 교체 요청에 `\u0000`, `\n` → 400이고 메시지가 `"traits[0].content: ..."`처럼 검증 단계 모양. 기존 습관은 그대로.
- `PetApiTest`: 21자 `speciesCode` → 400 INVALID_INPUT(404가 아님).
- 널 문자가 PostgreSQL에서 실제로 500을 내는지는, 검증을 잠시 빼고 PostgreSQL 17로 재현해 본 결과를 확정본에 적는다.
- 전체 테스트를 H2와 PostgreSQL 17에서 실행한다.

### 강의 문서

10강(습관 내용 제어 문자, 널 문자와 PostgreSQL, "넓히는 쪽이 안전하다"), 08강(테스트 수), 필요하면 02강·06강의 습관 검증 인용을 고친다.

### 구현 중 달라진 점과 발견한 것

- 설계안대로 구현했다(안 A, 습관 내용 제어 문자 전부 금지).
- **널 문자 500을 PostgreSQL 17에서 재현했다.** 검증이 없을 때 습관 내용 `\u0000`은 `ERROR: invalid byte sequence for encoding "UTF8": 0x00`(SQLState 22021)과 500이었다. H2에서는 같은 테스트가 다른 이유(줄바꿈 검증 부재)로 실패해서 널 문자 자체의 영향은 PostgreSQL에서만 보였다. 리뷰의 이 지적은 사실이었다.
- 테스트 3개를 추가했다(`PetTest` 1, `PetApiTest` 2). 수정 전에 모두 실패했다.
- 강의 문서: 10강에 "습관 내용도 막는다" 절을 추가하고 이전 문장을 고쳤다. 08강(테스트 수).

### 검증

- 전체 83개 테스트(5회차 80개 + 3개)가 H2와 PostgreSQL 17 모두에서 통과했다.

### 고려한 제약 사항

- 이미 저장된 습관 데이터는 없다(개발 단계).
- 응답 메시지에 입력값을 되돌려 넣지 않는다.

### 추후 재검토가 필요하면 (선택)

- 7단계에서 습관을 프롬프트로 조립할 때, 여러 줄이 필요하면 `PetTrait.content`만 줄바꿈을 허용하도록 완화한다(4-③ 중복 정책과 함께).
- 날짜 하한선: 서비스 정책(예: 1900년)이 정해지면 `Pet.validateDates`에 추가한다.

## 1차 리뷰 반영 8회차 (PR #8)

상태: 확정 (2026-12-10)

### 문제 / 배경

새 리뷰 워크플로(의사결정 기록과 커밋 제목을 맥락으로 주는 방식)가 PR #8에서 처음 돈 8번째 리뷰다. 4~7회차에 반복되던 지적(락 타임아웃, 스칼라 `@Lock`, `flushAutomatically`, `Species` 추가 SELECT)이 하나도 나오지 않았고, 잠금 순서와 `Pet.update`를 "기록대로"라고 확인했다. 지적은 둘이다.

| 번호 | 내용 | 결정 |
| --- | --- | --- |
| 2-1 | `PetCreateRequest.speciesCode`에 제어 문자 검증이 없다. 7회차에서 `@Size`만 붙이고 놓쳤다. `"DOG\u0000"`은 `@NotBlank`·`@Size`를 통과하고, `strip()`은 널 문자를 지우지 않으며, `findByCode`의 검색 조건 파라미터가 PostgreSQL에서 `0x00` 오류가 될 가능성이 있다 | 반영 |
| 1-1 | 강제 푸시 시 `BEFORE_SHA`가 없어 워크플로가 실패할 수 있다 | 안 함. 스크립트가 `git cat-file -e`로 존재를 확인하고 없으면 증분 diff를 비운다(PR #9에서 사라진 sha·전부 0인 sha로 검증). 리뷰는 스크립트를 볼 수 없어 "확인 필요"로 표시했다. `.sh`·`.py`를 리뷰 필터에 넣는 것은 별도 `setup` 브랜치 작업으로 한다 |

### 검토한 대안 (2-1)

| 안 | 내용 | 평가 |
| --- | --- | --- |
| A | DTO `@Pattern`만 | 서비스·`Species` 생성자 등 DTO를 거치지 않는 경로가 남는다 |
| B | `Species.normalizeCode`만 | 요청 단계에서 빨리 거절하지 못하고, 응답 메시지가 "필드: ..." 모양이 아니다 |
| **C** | **DTO `@Pattern` + `Species.normalizeCode`가 `requireNoControlChars` 호출** | **채택. 이름·품종·습관과 같은 두 겹 구조. 등록과 `Species` 생성자가 모두 `normalizeCode`를 거치므로 한 곳을 막으면 두 경로가 막힌다** |
| D | 종 코드를 `[A-Z0-9_]+` 같은 허용 목록 정규식으로 제한 | 더 엄격하지만 종 코드 형식 규칙이 지금 문서화되어 있지 않다. 코드가 늘면 그때 정한다 |

### 선택한 방법과 이유

- **안 C.** `PetCreateRequest.speciesCode`에 `@Pattern(regexp = Pet.NO_CONTROL_CHARS, message = "종 코드에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")`. `Species.normalizeCode`는 null을 그대로 돌려주는 기존 동작을 지키고, null이 아닐 때 `DomainPreconditions.requireNoControlChars(code, "speciesCode")`를 먼저 호출한다(400 `INVALID_INPUT`).
- `Pet.NO_CONTROL_CHARS`가 `Pet`에 있어 `Species`와 무관한 도메인 상수를 쓰는 어색함은 있으나, 이번에는 옮기지 않는다. 상수 이동은 쓰는 곳이 하나 더 생겼을 뿐 동작 변경이 아니고, 2차(사진·앨범)에서 사용처가 더 늘면 `DomainPreconditions`로 옮기는 것을 검토한다.
- **구현 전에 재현한다.** 검증 없이 `{"name":"뭉치","speciesCode":"DOG\u0000"}`가 PostgreSQL 17에서 실제로 500이 되는지 먼저 확인하고, 되지 않으면 결과를 있는 그대로 기록한다(리뷰의 추측일 수 있다).

### 테스트 계획

수정 전에 실패하는 것을 먼저 확인한다.

- `PetApiTest`: `speciesCode`에 `\u0000`, `\n`, `\t` → 400 `INVALID_INPUT`, 메시지가 `"speciesCode: ..."`(검증 단계), 저장된 반려동물 없음.
- `PetTest` 또는 신규 `SpeciesTest`: `Species.normalizeCode`가 제어 문자를 거부하고, 일반 값(" dog ", null)은 기존대로 동작.
- PostgreSQL 17에서 수정 전 재현(500 여부)과 수정 후 통과를 확인하고 전체 테스트를 H2·PostgreSQL 양쪽에서 실행한다.

### 강의 문서

10강(제어 문자 절에 종 코드 추가, 같은 종류의 구멍이 한 번 더 나온 점: 규칙을 한 곳에 두고 새 입력 필드에 빠짐없이 붙였는지 점검하는 습관), 08강(테스트 수).

### 구현 중 달라진 점과 발견한 것

- 설계안대로 구현했다(안 C). 테스트 3개를 추가했다(`PetApiTest` 1, 신규 `SpeciesTest` 2).
- **리뷰의 추측을 PostgreSQL 17에서 재현했다.** 검증이 없을 때 `speciesCode`의 `\u0000`은 `invalid byte sequence for encoding "UTF8": 0x00`과 500이었다. H2에서는 같은 테스트가 404로 실패해서 널 문자 문제 자체는 보이지 않는다. 리뷰의 지적이 사실이었다.
- 강의 문서: 10강에 "종 코드에서 한 번 더 나온 같은 구멍" 절을 추가했다. 08강(테스트 수).
- **PR 밖에서 발견한 것(범위 밖, 기록만)**: 2단계 회원가입의 `nickname`을 PostgreSQL 17로 확인했다. 널 문자(`"ab\u0000cd"`)는 **409**로 응답했다(데이터 오류가 잡혀 "중복" 계열 응답으로 바뀐 것으로 보인다. 500은 아니지만 400이 맞다). 줄바꿈(`"ab\ncd"`)은 **201로 가입된다**. 임시 테스트로 확인하고 지웠다. 별도 작업으로 다룰 항목이다(회원가입 닉네임 제어 문자 검증, 응답 코드 점검).

### 검증

- 전체 86개 테스트(7회차 83개 + 3개)가 H2와 PostgreSQL 17 모두에서 통과했다.

### 고려한 제약 사항

- 같은 종류의 문제가 이번 PR 밖에도 있을 수 있다. 2단계의 회원가입 `nickname`에는 제어 문자 검증이 없다(이메일은 `@Email`, 비밀번호는 ASCII 범위 정규식으로 제한됨). 이번 PR 범위가 아니므로 구현 중 PostgreSQL에서 확인만 하고, 결함이면 별도 작업으로 보고한다.
- 응답 메시지에 입력값을 되돌려 넣지 않는다.

### 추후 재검토가 필요하면 (선택)

- 2차에서 문자열 입력(사진 설명, 앨범 제목)이 생기면 같은 규칙을 처음부터 적용한다. 새 문자열 필드를 추가할 때 제어 문자 검사 여부를 점검 항목으로 둔다.
