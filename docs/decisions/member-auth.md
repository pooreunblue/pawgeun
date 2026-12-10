# 회원 가입·로그인·JWT 인증 의사결정 기록

## 문제 / 배경

Flutter 모바일 앱이 호출할 REST API 서버에 회원 가입, 로그인, 인증된 요청 식별이 필요하다. 이후 모든 기능(반려동물, 앨범, 메시지)이 "누구의 데이터인가"를 이 단계에 의존한다.

## 검토한 대안

| 주제 | 대안 | 비고 |
| --- | --- | --- |
| 인증 방식 | 서버 세션(쿠키) | 서버 상태 필요, 모바일 앱과 궁합이 약함, CSRF 대응 필요 |
|  | 자체 발급 JWT (선택) | 서버 무상태, 앱이 헤더로 전송 |
|  | 외부 IdP(OAuth2 Resource Server) | 지금 규모에 과함 |
| JWT 라이브러리 | jjwt 0.12.6 (선택) | API가 단순해 학습에 적합 |
|  | spring-security-oauth2-resource-server(Nimbus) | 표준 방식이지만 설정 개념이 늘어 학습 부담 |
| 토큰 구성 | 액세스 토큰만 (선택) | 단순. 유효 30분 |
|  | 액세스 + 리프레시 | 앱이 붙는 시점에 추가 |
| 비밀번호 해시 | BCrypt (선택) | Spring Security 기본, 솔트 내장 |
|  | Argon2 | 더 강하지만 추가 의존성과 튜닝 필요 |
| 테스트 DB | H2 인메모리 (선택) | 빠르고 Docker 불필요 |
|  | Testcontainers PostgreSQL | 운영과 동일하나 Docker 의존, 느림 |
| 필터 등록 | Security 체인에 `new`로 추가 (선택) | 중복 실행 방지 |
|  | `@Component` 등록 | 서블릿 필터로 한 번 더 등록될 수 있음 |

## 선택한 방법과 이유

- 자체 발급 JWT(HS256 명시) + jjwt. 서버 하나가 발급과 검증을 모두 하므로 대칭키로 충분하다.
- 액세스 토큰만 발급한다. 이유: 클라이언트 앱이 아직 없어 재발급 흐름을 검증할 수 없다. 대신 유효시간을 30분으로 짧게 둔다.
- 토큰 payload에는 회원 id(`sub`)만 담는다. 읽을 수 있는 영역이라 개인정보를 넣지 않는다.
- 로그인 실패는 이메일 없음/비밀번호 불일치를 모두 `LOGIN_FAILED`로 통일해 가입 여부 추측을 막는다.
- 이메일은 `trim` + 소문자로 정규화해 저장·조회한다.
- 비밀번호는 ASCII 출력 가능 문자 8~64자로 제한한다. BCrypt가 72바이트까지만 읽기 때문에 글자 수와 바이트 수를 일치시켰다.
- 엔티티를 응답에 쓰지 않고 `MemberResponse`를 쓴다. 해시 노출을 구조적으로 차단한다.
- 필터 체인 안에서 나는 401/403은 `@RestControllerAdvice`가 받지 못하므로, 같은 `ErrorCode`를 쓰는 진입점/거부 처리기를 `SecurityConfig`에 두었다.
- 인증된 요청에서도 컨트롤러가 회원을 조회하므로 탈퇴한 회원의 토큰은 `MEMBER_NOT_FOUND`로 막힌다.

## 고려한 제약 사항

- 서버가 발급한 액세스 토큰을 만료 전에 강제로 폐기할 수 없다. 탈퇴는 위 조회로 막지만, 계정 정지 같은 기능이 생기면 리프레시 토큰 또는 토큰 블랙리스트가 필요하다.
- `pawgeun.jwt.secret`은 기본값이 없다. 로컬·운영 모두 환경변수 `JWT_SECRET`을 주입해야 서버가 뜨며, 저장소에 어떤 키도 커밋하지 않는다. (공개된 기본값으로 운영 서버가 뜨는 사고를 막기 위함)
- 이메일 중복 검사와 저장 사이의 동시 요청은 DB 유니크 제약이 막고, `saveAndFlush`로 받은 `DataIntegrityViolationException`을 409로 변환한다.
- 로그인 시 이메일이 없어도 더미 해시와 BCrypt 비교를 해 응답 시간 차이를 줄였다. 로그인 횟수 제한(rate limit)은 아직 없으며 이후 단계에서 추가한다.
- Docker가 없는 환경에서도 테스트가 돌도록 테스트 DB는 H2(`MODE=PostgreSQL`)다. 운영 DB 고유 기능을 쓰는 시점에는 보장되지 않는다.

## 추후 재검토가 필요하면 (선택)

- Flutter 앱 연동 시: 리프레시 토큰, 토큰 저장 위치(보안 저장소), 로그아웃 처리.
- 데이터가 쌓이기 전: `ddl-auto=update`를 Flyway 마이그레이션으로 교체.
- PostgreSQL 고유 기능 사용 시: Testcontainers 도입.
- 소셜 로그인 도입 시: 회원 테이블에 제공자 정보 추가.

## 회원가입 입력의 제어 문자와 가입 예외 분류 (fix/signup-nickname-validation)

상태: 확정 (2026-12-10)

### 문제 / 배경

PR #8(반려동물) 리뷰 중, 반려동물 입력의 널 문자(`\u0000`)가 PostgreSQL에서 500이 되는 것을 이름·품종·습관·종 코드에서 차례로 고쳤다. 같은 종류의 구멍이 이 단계(2단계)에도 있는지 PostgreSQL 17로 확인했다. 확인한 것은 회원가입 `nickname`뿐이다.

| 입력 | 결과 | 문제 |
| --- | --- | --- |
| 닉네임 `ab\u0000cd` | **409** | 400이어야 한다. 데이터 오류가 "이미 가입된 이메일입니다"로 응답된다 |
| 닉네임 `ab\ncd` | **201, 가입됨** | 반려동물 이름에서는 막는 줄바꿈이 닉네임에는 들어간다 |

널 문자가 409가 되는 원인은 `MemberService.signUp`의 예외 처리다.

```java
} catch (DataIntegrityViolationException e) {
    // 동시 가입으로 existsByEmail 검사를 둘 다 통과한 경우
    throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
}
```

이 `catch`는 **모든** 데이터 무결성 예외를 "이메일 중복"으로 바꾼다. 의도는 유니크 제약 위반(동시 가입 경합) 하나인데, PostgreSQL의 `0x00` 오류(SQLState `22021`, "데이터 예외")도 같은 예외 타입으로 올라와 중복으로 둔갑한다. 실제 원인이 가려져서 앞으로 다른 제약(예: 길이 초과, NOT NULL)이 걸려도 "중복"으로 보인다.

추가로 확인할 후보(구현 전에 PostgreSQL에서 재현해서 사실인 것만 고친다): 로그인 `email`은 `@NotBlank`뿐이라 `LoginRequest.email`의 널 문자가 `findByEmail`의 검색 조건 파라미터로 가서 500이 될 수 있다. 가입의 `email`은 `@Email`이 막을 가능성이 있으나 확인한다.

### 검토한 대안

닉네임 검증

| 안 | 내용 | 평가 |
| --- | --- | --- |
| A | DTO `@Pattern`만 | `Member`를 DTO 밖에서 만드는 경로(테스트, 이후 소셜 로그인 가입 등)가 남는다 |
| **B** | **DTO `@Pattern` + `Member` 생성자에서 `DomainPreconditions.requireNoControlChars`** | **채택. 반려동물 입력과 같은 두 겹 구조** |

가입 예외 분류

| 안 | 내용 | 평가 |
| --- | --- | --- |
| 현상 유지 | 모든 `DataIntegrityViolationException`을 409로 | 원인이 가려진다. 이번 널 문자 사례가 그 증거다 |
| 가입 전에 모든 필드를 검증해 위반이 없게 한다 | DTO·엔티티 검증으로 길이·널 문자 등을 막는다 | 필요하지만 충분하지 않다. 검증이 못 막는 DB 오류가 언제든 생긴다 |
| **유니크 위반일 때만 409, 나머지는 다시 던진다** | 예외의 원인 사슬에서 SQLState를 읽어 `23505`(unique_violation)이면 `EMAIL_DUPLICATED`, 아니면 그대로 던져 500과 오류 로그를 남긴다 | **채택. H2와 PostgreSQL 모두 `23505`를 쓴다. 예상 못 한 DB 오류가 "중복"으로 둔갑하지 않는다** |
| 제약 이름으로 구분 | `uk_member_email` 같은 이름을 읽는다 | 제약 이름이 DB·Hibernate마다 다르고 지금은 자동 생성 이름이라 깨지기 쉽다 |

상수 위치

`Pet.NO_CONTROL_CHARS`가 `pet` 모듈에 있어서 `auth` 모듈의 DTO가 쓰려면 `pet.domain.Pet`을 import해야 한다. 모듈 의존이 거꾸로 가므로, 사용처가 둘 이상이 된 지금 `DomainPreconditions.NO_CONTROL_CHARS`(`global.validation`)로 옮긴다. PR #8 8회차 설계안에 "사용처가 늘면 옮긴다"고 적어 둔 항목이다.

### 선택한 방법과 이유

1. **상수 이동**: `Pet.NO_CONTROL_CHARS` → `DomainPreconditions.NO_CONTROL_CHARS`. `PetCreateRequest`, `PetUpdateRequest`, `PetTraitsRequest`와 `Pet`의 참조를 모두 바꾼다. 값(`[^\p{Cc}]*`)과 의미는 그대로다.
2. **닉네임**: `SignUpRequest.nickname`에 `@Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS, message = "닉네임에는 줄바꿈이나 제어 문자를 쓸 수 없습니다.")`. `Member` 생성자에서 `DomainPreconditions.requireNoControlChars(nickname, "nickname")`.
3. **가입 예외**: `signUp`의 `catch`에서 원인 사슬을 따라 `SQLException`의 SQLState가 `23505`일 때만 `EMAIL_DUPLICATED`로 바꾸고, 아니면 예외를 그대로 던진다. 판정 로직은 `MemberService` 안의 작은 private 메서드로 두고, 설명 주석에 "왜 SQLState인가"를 적는다.
4. **구현 전 재현**: PostgreSQL 17에서 (a) 닉네임 널 문자 409, (b) 줄바꿈 가입, (c) 가입 `email`·로그인 `email`의 널 문자 결과를 먼저 확인한다. 사실로 확인된 것만 고친다. 로그인 `email`이 500이면 `LoginRequest.email`에 같은 `@Pattern`을 붙인다(가입 여부를 알려 주지 않도록 형식 오류는 400, 없는 계정과 틀린 비밀번호는 기존대로 `LOGIN_FAILED`).

### 테스트 계획

수정 전에 실패하는 것을 먼저 확인한다.

- `AuthApiTest`: 닉네임에 `\u0000`, `\n`, `\t` → 400 `INVALID_INPUT`, 메시지가 `"nickname: ..."`, 가입된 회원 없음. 일반 공백·한글·이모지 닉네임은 가입된다.
- 단위 테스트: `Member` 생성이 제어 문자 닉네임을 거부한다(DTO 우회 경로).
- 가입 예외 분류: 이메일 중복이 여전히 409 `EMAIL_DUPLICATED`(동시 가입 경합 테스트가 이미 있으면 그대로 통과). 유니크 위반이 아닌 `DataIntegrityViolationException`은 409로 둔갑하지 않는다(서비스 단위 테스트에서 리포지토리를 대체해 `22021` SQLState 예외를 던져 확인).
- 재현으로 사실이 확인되면 로그인 `email`의 널 문자 → 400.
- 전체 테스트를 H2와 PostgreSQL 17에서 실행한다.

### 강의 문서

2단계 강의: 06강(DTO와 검증에 닉네임 제어 문자), 07강(예외 처리: `DataIntegrityViolationException`을 뭉뚱그려 409로 바꾸면 원인이 가려진다는 사례), 05강(동시 가입과 유니크 제약 부분에 "SQLState로 구분"), 08강(테스트). 3단계 10강과 의사결정 기록의 `Pet.NO_CONTROL_CHARS` 언급은 새 위치로 고친다.

### 구현 중 달라진 점과 발견한 것

- 설계안대로 구현했다. `Pet.NO_CONTROL_CHARS`는 `DomainPreconditions.NO_CONTROL_CHARS`로 옮기고 반려동물 DTO 세 곳과 `Pet`의 참조를 바꿨다.
- **PostgreSQL 17 재현 결과(수정 전)**: 가입 닉네임 널 문자 → 409, 닉네임 줄바꿈 → 201, 가입 이메일 널 문자 → 400(`@Email`이 막음), **로그인 이메일 널 문자 → 500**. 마지막은 설계 당시 "후보"였는데 사실로 확인되어 `LoginRequest.email`에 `@Pattern`을 붙였다. 가입 이메일은 이미 막혀 있어 바꾸지 않았다.
- 로그인 이메일은 형식 오류만 400이고, 없는 계정과 틀린 비밀번호는 기존대로 `LOGIN_FAILED`(401)다. 계정 존재 여부는 노출되지 않는다.
- 테스트 9개를 추가했다: `AuthApiTest` 3, `MemberTest` 2, `MemberServiceSignUpTest` 3, `MemberUniqueViolationTest` 1. 수정 전에는 `AuthApiTest` 2개, `MemberServiceSignUpTest` 2개, `MemberTest` 1개가 실패했다(유니크 위반 → 409와 정상 닉네임 테스트는 회귀 확인용이라 수정 전에도 통과). `MemberUniqueViolationTest`는 "유니크 위반 원인 사슬에 SQLState `23505`가 있다"는 설계의 전제를 H2와 PostgreSQL에서 확인한다.
- 강의 문서: 2단계 05강(SQLState 구분), 06강(닉네임·로그인 이메일 `@Pattern`), 07강(무결성 예외를 뭉뚱그리면 안 되는 이유), 08강("H2가 숨긴 것을 PostgreSQL이 드러냈다" 절), README. 3단계 10강의 상수 위치 설명도 고쳤다.

### 검증

- 전체 95개 테스트(PR #8 머지 시점 86개 + 9개)가 H2와 PostgreSQL 17 모두에서 통과했다.

### 고려한 제약 사항

- `DataIntegrityViolationException`을 구분하는 SQLState는 DB 표준(`23505`)이라 H2(`MODE=PostgreSQL`)와 PostgreSQL에서 같다. 다른 DB로 바뀌면 같은 값을 쓰는지 확인한다.
- 닉네임의 앞뒤 공백을 떼지는 않는다(현재 동작 유지). 이 작업은 제어 문자와 예외 분류만 다룬다.
- 기존 가입자 중 닉네임에 제어 문자가 이미 들어간 데이터가 있는지는 운영 데이터가 없는 개발 단계라 확인하지 않는다.

### 추후 재검토가 필요하면 (선택)

- 새 문자열 입력 필드를 추가할 때마다 제어 문자 검사를 점검 항목으로 둔다(소셜 로그인의 프로필 이름 등).
- 닉네임 정책(앞뒤 공백, 금칙어, 중복 허용 여부)은 앱 화면이 정해질 때 정한다.

### Gemini 리뷰 반영 (PR #11)

- **가입 이메일의 C1 제어 문자**: 직접 재현했다. `@Email`은 NUL·탭·줄바꿈·U+001F·DEL은 막지만 U+0080·U+0085·U+009F는 통과시킨다. 그래서 가입은 201인데 로그인은 `@Pattern` 때문에 400인 계정이 생길 수 있었다. 앞 절의 "가입 이메일은 이미 막혀 있다"는 NUL에 한해서만 맞았다. `SignUpRequest.email`에도 `NO_CONTROL_CHARS` `@Pattern`을 붙였다(엄격하게 시작하고 나중에 완화하는 쪽이 안전하다).
- **로그인 이메일 `@Size(max = 100)`**: 가입 상한과 같다. 100자를 넘는 이메일은 가입할 수 없으므로 정상 사용자에게 영향이 없다.
- **테스트 정리**: `MemberUniqueViolationTest`는 서비스와 같게 원인 사슬 전체에서 `23505`를 찾고, `@AfterEach`로도 비운다. 닉네임 제어 문자 테스트는 `@ParameterizedTest`로 바꿔 실패한 입력이 바로 보이게 했고, 전체 패키지 경로는 import로 정리했다.
- **반영하지 않은 것**: `isUniqueViolation`의 `getNextException()` 탐색과 순환 방어. 현재는 `IDENTITY` 키와 단건 `saveAndFlush`라 `getCause()` 사슬에 `23505`가 있음을 테스트로 확인했고, 길이 2 이상의 순환 원인 사슬은 실제로 생기지 않는다. JDBC 배치 경로를 도입할 때 다시 본다. 500 로깅은 이미 `GlobalExceptionHandler.handleUnexpected`가 `log.error`로 스택 트레이스를 남긴다.

### Gemini 2차 리뷰 반영 (PR #11)

- **`Member` 생성자의 이메일 검증(반영)**: 닉네임만 도메인에서 막고 이메일은 DTO에만 의존했다. DTO를 거치지 않는 경로(내부 호출, 이후 소셜 로그인)에서 NUL은 PostgreSQL 500, C1 문자는 로그인 불가 계정을 만든다. 닉네임과 같은 두 겹 방어(DTO + 도메인)로 맞췄고 `MemberTest`에 케이스를 추가했다.
- **테스트 단언(반영)**: 가입 이메일 C1 테스트에 `message`가 `email: `로 시작하는지, 로그인 이메일 길이 테스트에 `code == INVALID_INPUT`을 추가해 엉뚱한 이유의 400을 걸러낸다.
- **`LoginRequest.password`의 `@Size(max = 64)`(반영하지 않음)**: `BCryptPasswordEncoder.matches()`에 72·73·1,000·5,000,000자를 넣어 확인했다. 예외 없이 `false`가 나오고 시간도 약 70ms로 같다(BCrypt는 앞 72바이트만 읽는다). 500도 DoS 증폭도 없다. 붙이면 64자 초과가 401에서 400으로 갈라질 뿐 얻는 것이 없다. 요청 본문 크기는 서버의 요청 크기 제한이 다룰 문제다.

### Gemini 3차 리뷰 판단 (PR #11)

- **`Member` 생성자의 null·빈 값 방어와 이메일 정규화(반영하지 않음)**: `requireNoControlChars`가 null을 통과시키는 것은 설계대로다(반려동물의 선택 필드 `breed`도 같은 함수를 쓴다). 필수값 검사는 `requireText`·`requireNonNull`이 따로 맡는다. 현재 `Member`를 만드는 곳은 `MemberService.signUp` 하나이고, 그 앞에서 DTO의 `@NotBlank`와 `normalizeEmail`이 걸러 준다. 이메일 정규화는 가입과 로그인이 `MemberService.normalizeEmail`을 함께 써서 한 규칙을 공유하므로, `Member`에 따로 두면 규칙이 두 곳으로 갈라질 위험이 있다. 이번 PR 범위(제어 문자와 예외 분류)도 아니다.
- **`MemberTest`의 `@ParameterizedTest` 전환(반영하지 않음)**: `.as(bad)`로 실패한 입력이 이미 드러나서 필수가 아니다.
- **추후 재검토**: 소셜 로그인처럼 `MemberService.signUp`을 거치지 않는 `Member` 생성 경로가 생기면, `passwordHash`를 포함한 `Member` 필수값 검증(null·공백)과 이메일 정규화의 위치를 함께 설계한다.

### Gemini 4차 리뷰 판단 (PR #11)

- **회원 길이 상수 중앙화(반영하지 않음)**: 이메일 100자는 `SignUpRequest`와 `LoginRequest`에, 닉네임 2~30자는 `SignUpRequest`에 숫자로 적혀 있다. 한쪽만 바꾸면 어긋날 수 있다는 지적은 맞지만, 이번 PR의 목적(제어 문자와 예외 분류)과 다른 리팩터링이다. 값이 지금 일치하고 테스트가 있으므로 회원 도메인을 다시 손볼 때 `Member`에 `EMAIL_MAX_LENGTH` 등을 두고 DTO가 참조하게 한다.
- **`deleteAll()` → `deleteAllInBatch()`(반영하지 않음)**: 데이터가 최대 1건이라 차이가 없고, `AuthApiTest`도 `deleteAll()`을 쓰므로 여기만 바꾸면 일관성이 깨진다.
- **유니크 제약이 `email` 하나라는 전제(기록)**: 지금은 `23505`가 곧 이메일 중복이라 SQLState만 봐도 정확하다. 닉네임 중복 금지나 소셜 로그인(제공자+식별자 유니크)으로 `member`에 두 번째 유니크 제약이 생기면 다른 컬럼 충돌도 `EMAIL_DUPLICATED`로 응답된다. 그때 `@UniqueConstraint(name = "uk_member_email", ...)`처럼 제약 이름을 지정하고, 제약 이름으로 분기하도록 `isUniqueViolation`을 함께 설계한다.

### Gemini 5차 리뷰 반영 (PR #11)

- **로그인 이메일 제어 문자 테스트 확장(반영)**: 로그인 테스트가 NUL 한 건뿐이어서 가입 이메일 테스트와 비대칭이었다. 이번 PR이 다룬 문제가 "가입은 되는데 로그인만 400" 같은 비대칭이므로, 로그인도 NUL·줄바꿈·U+0080·U+0085·U+009F를 `@ParameterizedTest`로 검증한다. 동작은 이미 맞아 수정 전에도 통과하는 회귀 방지용 테스트다.
