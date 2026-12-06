# 반려동물·앨범 의사결정 기록

상태: 1차 확정 (2026-11-26) · 2차 미작성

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
