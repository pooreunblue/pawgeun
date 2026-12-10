# 06. 날짜 검증과 Clock 주입: "오늘"은 누가 정하는가

> 이 강의 한 줄 요약: **"오늘보다 미래면 안 된다"는 규칙은 단순해 보이지만, "오늘"이 서버마다·시간대마다·테스트마다 달라진다. 그래서 "오늘"을 코드 곳곳에서 직접 묻지 말고, 하나의 시계를 주입받아 쓴다.**

## 1. 왜 필요한가

반려동물에는 날짜가 셋 있다. 생일, 입양일, 이별 날짜. 말이 안 되는 조합이 있다.

- 내일 태어난 강아지 (미래 날짜)
- 태어나기 전에 입양됨 (입양일 < 생일)
- 입양하기 전에 이별함 (이별 날짜 < 입양일)

이런 데이터가 들어오면 타임라인(F13)이 꼬이고, 6단계에서 "함께한 지 n일" 같은 메시지가 음수가 된다. 기일 알림(F12)이 엉뚱한 날 울릴 수도 있다. 슬픔을 다루는 앱에서 날짜 실수는 특히 아프다.

## 2. 검증은 어디에서 하나

### 형식 검사 vs 업무 규칙

| 종류 | 예 | 어디서 | 이 프로젝트 |
| --- | --- | --- | --- |
| 형식 | "2026-13-45"는 날짜가 아니다 | JSON 변환 단계 | Jackson이 `LocalDate` 변환에 실패 → 400 |
| 단일 필드 | 이름 20자 이하 | DTO의 Bean Validation | `@Size(max = 20)` |
| 여러 필드 + 기존 값 | 입양일 ≥ 생일 | **엔티티** | `Pet.validateDates` |

Bean Validation에도 `@PastOrPresent`가 있다. "오늘 이전이어야 한다"를 어노테이션 하나로 쓸 수 있다. 그런데 쓰지 않았다. 이유가 둘 있다.

1. **"오늘"의 기준을 바꿀 수 없다.** `@PastOrPresent`는 JVM의 기본 시간대로 오늘을 정한다. 서버가 UTC로 돌면 한국 시간 오전 0시~9시 사이에는 "어제"가 오늘이 된다. 한국 날짜로 오늘 태어난 강아지를 등록할 수 없게 된다(설정으로 바꿀 수는 있지만 검증기 전역에 영향을 준다).
2. **PATCH에서는 요청만 봐서 판단할 수 없다.** 생일만 바꾸는 요청이 와도, 기존 입양일과 비교해야 한다. DTO는 기존 값을 모른다. 03강에서 본 것처럼 **수정 후의 전체 상태**를 아는 곳은 엔티티뿐이다.

### 비유: 출입국 심사관

서류 양식이 맞는지(날짜 칸에 날짜가 적혔는지)는 접수 창구(DTO)가 본다. 그런데 "입국일이 출국일보다 앞선다"처럼 서류 내용끼리의 모순, 그리고 "이 사람의 기존 기록과 맞는가"는 기록 전체를 볼 수 있는 심사관(엔티티)이 본다.

## 3. 시간대: 같은 순간, 다른 날짜

```text
2026-11-26 08:30 (한국, UTC+9)
2026-11-25 23:30 (UTC)
```

같은 순간인데 날짜가 다르다. `LocalDate.now()`는 **JVM 기본 시간대**로 날짜를 계산한다. 그 기본값은 서버가 어디서 어떻게 설정되었느냐에 따라 달라진다. 로컬 맥북은 Asia/Seoul, 클라우드 서버나 Docker 컨테이너는 흔히 UTC다.

이 앱의 사용자는 한국에 있다. "오늘 무지개다리를 건넜어요"의 오늘은 **한국 날짜**여야 한다.

```java
// ClockConfig.java
@Configuration
public class ClockConfig {
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    @Bean
    public Clock clock() {
        return Clock.system(ZONE);      // 지금 이 순간을, 한국 시간대로 읽는 시계
    }
}
```

## 4. Clock 주입: 벽시계를 직원에게 건네주기

### 비유

직원마다 각자 손목시계를 보고 일하면(`LocalDate.now()`), 누구 시계는 빠르고 누구 시계는 다른 나라 시간이다. 회사가 **벽시계 하나를 걸어 두고** 모두 그것만 보게 하면 기준이 하나가 된다. 테스트할 때는 그 벽시계를 "항상 2026년 11월 26일을 가리키는 시계"로 바꿔 걸면 된다.

### 코드

```java
// PetService.java
private final Clock clock;      // 스프링이 ClockConfig의 빈을 넣어 준다

private LocalDate today() {
    return LocalDate.now(clock);    // JVM 기본 시간대가 아니라 주입받은 시계 기준
}

public Pet register(Long memberId, PetCreateRequest request) {
    ...
    Pet pet = new Pet(owner, species, request.name(), ..., today());   // 오늘을 인자로 넘긴다
}
```

엔티티는 `Clock`을 모른다. **"오늘"을 인자로 받는다.** 엔티티는 스프링 빈이 아니라서 주입을 받을 수 없고, 받을 수 있더라도 엔티티가 시계 같은 외부 장치에 의존하면 테스트가 어려워진다. "오늘이 며칠인가"는 서비스가 정하고, "그 오늘을 기준으로 날짜가 말이 되는가"는 엔티티가 판단한다.

### 테스트가 쉬워진다

```java
// PetTest.java
private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);

@Test
void 미래_날짜는_거부한다() {
    assertThatThrownBy(() -> pet(TODAY.plusDays(1), null, null))
            .hasMessageContaining("birthDate");
}

@Test
void 오늘은_허용한다() {
    Pet pet = pet(TODAY, TODAY, TODAY);
    ...
}
```

"오늘"이 고정이라 이 테스트는 1년 뒤에 돌려도, 자정 직전에 돌려도 결과가 같다. `LocalDate.now()`를 직접 썼다면 "오늘은 허용한다" 같은 경계값 테스트는 자정을 넘기는 순간 실패할 수 있다.

통합 테스트(`PetApiTest`)는 실제 시계를 쓰는 서버를 띄우므로, 테스트 쪽도 **같은 시간대**로 내일을 계산한다.

```java
LocalDate tomorrow = LocalDate.now(ClockConfig.ZONE).plusDays(1);
```

테스트가 `LocalDate.now()`(JVM 기본 시간대)를 쓰면, CI 서버가 UTC일 때 한국 시간 0~9시 사이에 "내일"이 서버 기준으로는 "오늘"이 되어 테스트가 깨진다.

## 5. 이 프로젝트의 규칙 읽기

```java
// Pet.java
private void validateDates(LocalDate today) {
    requireNotFuture(birthDate, "birthDate", today);
    requireNotFuture(adoptedDate, "adoptedDate", today);
    requireNotFuture(passedDate, "passedDate", today);
    requireNotBefore(adoptedDate, "adoptedDate", birthDate, "birthDate");
    requireNotBefore(passedDate, "passedDate", birthDate, "birthDate");
    requireNotBefore(passedDate, "passedDate", adoptedDate, "adoptedDate");
}

/** later가 earlier보다 앞서면 안 된다. 같은 날은 허용한다(태어난 날 입양 등). */
private static void requireNotBefore(LocalDate later, String laterField,
                                     LocalDate earlier, String earlierField) {
    if (later != null && earlier != null && later.isBefore(earlier)) {
        throw new BusinessException(ErrorCode.INVALID_INPUT,
                laterField + "는 " + earlierField + "보다 앞설 수 없습니다.");
    }
}
```

- **null은 "모름"이다.** 유기견을 입양했다면 생일을 모를 수 있다. 비교 대상 중 하나라도 null이면 그 규칙은 건너뛴다.
- **같은 날은 허용한다.** `isBefore`는 "엄격하게 앞선가"다. 태어난 날 입양하거나, 입양한 날 떠나보내는 일도 실제로 있다.
- **이유를 알려 준다.** 같은 `INVALID_INPUT`이라도 메시지에 어느 필드가 왜 틀렸는지 적는다. 이를 위해 `BusinessException`에 메시지를 받는 생성자를 추가했고, `GlobalExceptionHandler.handleBusiness`가 그 메시지를 응답에 싣는다.

```json
{ "code": "INVALID_INPUT", "message": "birthDate는 오늘 이후일 수 없습니다." }
```

앱은 `code`로 분기하고, `message`는 사용자에게 보여 주거나 개발 중에 원인을 찾는 데 쓴다.

## 6. 흔한 함정

1. **`LocalDate.now()`를 여기저기 쓰기.** 시간대가 숨고, 테스트가 날짜에 따라 깨진다. 이 프로젝트에서는 `Clock` 빈만 쓴다.
2. **`LocalDateTime`으로 날짜를 다루기.** 생일은 "날짜"이지 "순간"이 아니다. `LocalDateTime`으로 저장하면 자정 기준, 시간대 변환이 끼어들어 하루씩 밀리는 버그가 생긴다. 날짜는 `LocalDate`, 순간은 `Instant`(또는 시간대가 붙은 타입)로 구분한다.
3. **앱이 보낸 "오늘"을 믿기.** 앱이 `today`를 보내게 하면, 사용자의 휴대폰 날짜 설정에 따라 규칙이 바뀐다. 기준 시각은 서버가 정한다.
4. **`BaseTimeEntity`의 생성 시각과 헷갈리기.** `createdAt`은 `LocalDateTime`이고 JVM 기본 시간대로 찍힌다(JPA Auditing). 이것은 "서버가 기록한 순간"이라 지금은 문제가 없지만, 사용자에게 날짜로 보여 줄 때는 시간대를 의식해야 한다. 서버 JVM 시간대를 `-Duser.timezone=Asia/Seoul`로 고정하는 것도 배포 단계에서 함께 검토한다.

## 7. 대안과 비교

| 방법 | 장점 | 단점 |
| --- | --- | --- |
| `@PastOrPresent` | 어노테이션 하나 | 시간대 고정이 어렵고, 여러 필드·기존 값과 비교할 수 없다 |
| 클래스 수준 커스텀 검증기(`@ValidPetDates`) | DTO에서 한 번에 검사 | PATCH에서 기존 값을 모른다 |
| **엔티티 메서드 + 주입한 `Clock` (선택)** | 수정 후 전체 상태를 검사하고, "오늘"을 고정할 수 있다 | 검증 코드가 엔티티 안에 있어 엔티티가 길어진다 |
| `LocalDate.now()` 직접 호출 | 가장 짧다 | 시간대가 숨고 테스트가 날짜에 따라 깨진다 |

## 직접 해 보기

1. `PetTest`의 `TODAY`를 `LocalDate.of(2016, 1, 1)`로 바꿔 보자. 어떤 테스트가 실패하는가? 왜 그런지 설명하고 되돌리자.
2. `ClockConfig.clock()`을 잠시 `Clock.fixed(Instant.parse("2015-01-01T00:00:00Z"), ZONE)`으로 바꾸고 서버를 띄워 생일 `2015-03-01`인 반려동물을 등록해 보자. 응답을 확인하고 되돌리자.
3. 생각해 보기: UTC 기준 `2026-11-25T20:00:00Z`는 한국 날짜로 며칠인가? 이 순간에 `LocalDate.now(ZoneOffset.UTC)`와 `LocalDate.now(ZoneId.of("Asia/Seoul"))`는 각각 무엇을 돌려줄까?
