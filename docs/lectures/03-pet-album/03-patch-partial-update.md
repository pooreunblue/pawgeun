# 03. PATCH 부분 수정: "안 보냄"과 "지움"은 다르다

> 이 강의 한 줄 요약: **PATCH는 "바꿀 것만 보낸다"는 약속이다. 그런데 JSON에서 "보내지 않음"과 "null을 보냄"이 자바에서는 둘 다 null이 된다. 이 구분이 필요한 곳에는 따로 표현할 방법을 정해야 한다.**

## 1. 왜 필요한가

반려동물 정보를 고칠 때 앱은 바뀐 것만 보내고 싶다. 이름만 고쳤는데 생일, 입양일, 품종을 전부 다시 보내야 한다면, 앱이 예전 값을 정확히 들고 있어야 하고, 실수로 빈 값을 보내면 멀쩡한 데이터가 지워진다.

### 비유: 수정 신청서의 빈칸

주민센터의 "정보 변경 신청서"에는 칸이 여러 개 있다. 주소만 바꾸려면 주소 칸만 채우고 나머지는 **비워서** 낸다. 담당자는 빈칸을 보고 "이건 안 바꾸는구나"라고 이해한다. 빈칸을 "전화번호를 지워 주세요"로 해석하는 담당자는 없다.

그런데 **정말로 지우고 싶을 때**는 어떻게 할까? 빈칸으로는 표현할 수 없다. 그래서 신청서에 "□ 전화번호 삭제" 같은 **체크 칸을 따로** 둔다. 이 프로젝트의 `clearPassedDate`가 바로 그 체크 칸이다.

## 2. PUT과 PATCH

| | PUT | PATCH |
| --- | --- | --- |
| 의미 | 이 자원을 **보낸 내용으로 통째로 바꿔라** | 보낸 부분**만** 바꿔라 |
| 안 보낸 필드 | 지워진다(또는 오류) | 그대로 남는다 |
| 이 프로젝트 | `PUT /api/pets/{id}/traits` (습관 목록 전체 교체) | `PATCH /api/pets/{id}` (반려동물 정보 일부 수정) |

습관 목록은 "목록 자체가 하나의 값"이다. 앱이 목록 화면에서 추가·삭제·순서 변경을 한 뒤 결과를 통째로 보내는 것이 자연스러워서 PUT으로 했다. 반려동물 정보는 칸마다 따로 고치는 화면이라 PATCH로 했다.

## 3. 동작 원리: JSON의 세 가지 상태가 자바에서 두 가지가 된다

JSON에는 필드마다 세 가지 상태가 있다.

```json
{ }                          // ① passedDate를 보내지 않음
{ "passedDate": null }       // ② passedDate를 null로 보냄
{ "passedDate": "2026-01-10" } // ③ 값을 보냄
```

그런데 Jackson이 이것을 record로 바꾸면 ①과 ② 모두 `passedDate == null`이 된다. 자바 객체만 봐서는 "안 보낸 것"인지 "지우라는 것"인지 알 수 없다.

### 선택지

| 방법 | 동작 | 문제 |
| --- | --- | --- |
| null = 변경 없음, 지우기는 불가 | 단순하다 | 이별 날짜를 실수로 넣으면 되돌릴 수 없다 |
| null = 지움 | ②를 지우기로 해석한다 | ①도 null이라, 이름만 바꾸려 했는데 이별 날짜가 지워진다 |
| `Optional<LocalDate>`로 구분 | 안 보냄 → null, null 보냄 → `Optional.empty()` | Jackson의 부재·null 처리 규칙을 알아야 하고, 코드만 봐서는 동작이 잘 안 보인다 |
| `JsonNullable<T>` (외부 라이브러리) | 세 상태를 정확히 표현한다 | 의존성이 하나 늘고, 검증 어노테이션과 함께 쓰려면 설정이 필요하다 |
| **null = 변경 없음 + 전용 플래그 (선택)** | `clearPassedDate: true`면 지운다 | 필드가 하나 늘지만, 요청만 봐도 의도가 분명하다 |

이 앱에서 이별 날짜는 **감정적으로 무거운 값**이다. "실수로 지워짐"과 "지울 수 없음" 모두 피해야 한다. 그래서 가장 명시적인 방법을 골랐다.

## 4. 이 프로젝트의 코드 읽기

### 요청 DTO

```java
// PetUpdateRequest.java
public record PetUpdateRequest(
        @Size(max = Pet.NAME_MAX_LENGTH) @Pattern(regexp = "(?s).*\\P{javaWhitespace}.*", message = "공백만으로는 이름을 지을 수 없습니다.")
        String name,
        @Size(max = Pet.BREED_MAX_LENGTH)
        String breed,
        LocalDate birthDate,
        LocalDate adoptedDate,
        LocalDate passedDate,
        Boolean clearPassedDate
) {
    public boolean shouldClearPassedDate() {
        return Boolean.TRUE.equals(clearPassedDate);
    }
}
```

눈여겨볼 점이 넷 있다.

1. **`@NotBlank`를 쓰지 않았다.** 등록(`PetCreateRequest`)에서는 이름이 필수라 `@NotBlank`다. 그런데 `@NotBlank`는 null도 거부한다. PATCH에서 null은 "안 바꿈"이라는 정상적인 뜻이므로 쓸 수 없다. 대신 `@Pattern`을 썼다. Bean Validation의 `@Pattern`과 `@Size`는 **null이면 검사하지 않고 통과**시킨다. 그래서 "보냈다면 공백만은 안 된다"를 표현할 수 있다.
2. **`(?s)`**: 정규식의 `.`은 기본적으로 줄바꿈과 맞지 않는다. `(?s)`를 붙여야 줄바꿈이 섞인 이름도 올바르게 검사한다. 이름과 품종에는 제어 문자를 금지하는 `@Pattern(regexp = "[^\\p{Cc}]*")`도 붙어 있다. 이것은 `.`을 쓰지 않는 부정 문자 클래스라 `(?s)`가 필요 없다(10강).
4. **`\P{javaWhitespace}`**: "공백이 아닌 글자가 하나라도 있는가"를 뜻한다. 1차 구현에서는 `\S`를 썼다. 그런데 `\S`는 ASCII 공백만 공백으로 봐서, 전각 공백(`U+3000`)만 보낸 이름이 검사를 통과한 뒤 엔티티의 `strip()`에 깎여 빈 문자열로 저장됐다. PR 리뷰에서 지적받아 고친 버그이고, 자세한 내용은 10강에서 다룬다.
3. **`Boolean`(객체)과 `shouldClearPassedDate()`**: 안 보내면 null이다. `Boolean.TRUE.equals(...)`는 null이어도 안전하게 false를 돌려준다. `if (request.clearPassedDate())`처럼 바로 쓰면 null일 때 `NullPointerException`이 난다.

### 엔티티의 update

```java
// Pet.java
public void update(String name, String breed, LocalDate birthDate, LocalDate adoptedDate,
                   LocalDate passedDate, boolean clearPassedDate, LocalDate today) {
    if (passedDate != null && clearPassedDate) {          // ① 모순된 요청은 거부
        throw new BusinessException(ErrorCode.INVALID_INPUT,
                "passedDate와 clearPassedDate는 함께 보낼 수 없습니다.");
    }
    // ② 새 값을 먼저 계산한다. null이면 "안 보냄"이라 현재 값을 그대로 쓴다
    String nextName = name != null ? normalizeName(name) : this.name;   // 보냈다면 비어 있으면 안 되고 길이도 확인 (10강)
    String nextBreed = breed != null ? normalizeBreed(breed) : this.breed; // ③ 빈 문자열은 "지움"
    LocalDate nextBirthDate = birthDate != null ? birthDate : this.birthDate;
    ...
    LocalDate nextPassedDate = clearPassedDate ? null : (passedDate != null ? passedDate : this.passedDate);
    validateDates(nextBirthDate, nextAdoptedDate, nextPassedDate, today);  // ④ 바뀐 뒤의 전체 상태를 검사

    this.name = nextName;                                 // ⑤ 모두 통과한 뒤에야 한꺼번에 대입
    ...
    changePassedDate(nextPassedDate);
}
```

- **① 모순 거부**: "2026-01-10으로 바꾸고, 동시에 지워라"는 말이 안 된다. 어느 한쪽을 조용히 이기게 하지 않고 400으로 알려 준다.
- **③ 품종은 빈 문자열로 지운다**: 글자 칸은 "빈 문자열"이라는 자연스러운 지움 표현이 있다. 날짜에는 그런 값이 없어서 플래그가 필요했다. 같은 문제라도 타입에 따라 답이 다르다.
- **④ 바뀐 뒤의 상태를 검사한다**: 생일만 보냈어도 기존 입양일과 비교해야 한다. 요청에 담긴 값만 보면 이 오류를 놓친다. 그래서 엔티티가 **수정 후에 되는 자기 상태 전체**(`next...` 값들)를 검사한다(06강).
- **⑤ 검사가 끝난 뒤에 대입한다**: 처음에는 필드를 먼저 바꾸고 마지막에 검사했다. 5회차 리뷰 뒤에 순서를 뒤집었다.

### 실패하면 반쯤 바뀐 상태가 남지 않나?

예전 코드는 필드를 먼저 바꾸고 마지막에 검사해서, ④에서 예외가 나면 `this.name`이 이미 바뀐 채 남았다. 웹 요청에서는 `BusinessException`이 `RuntimeException`이라 트랜잭션이 **롤백**되고 객체도 버려져서 DB에는 반영되지 않았다(2단계 05강의 계좌 이체). 그러나 롤백에 기대는 보호는 엔티티를 단위 테스트에서 직접 쓰거나, 예외를 잡고 계속하는 호출자에게는 통하지 않는다. 엔티티가 스스로 지켜야 하는 불변식(10강)에 맞지 않아서, 지금은 **새 값을 지역 변수에 계산하고 검증을 모두 통과한 뒤에만 대입한다.** 검증에 실패한 객체는 호출 전과 같다. 테스트가 이것을 확인한다.

```java
// PetApiTest.java: DB 쪽 확인 (엔티티 객체 쪽 확인은 PetTest.수정이_검증에_실패하면_객체는_하나도_바뀌지_않는다)
@Test
void 검증에_실패한_수정은_DB에_반영되지_않는다() {
    // 이름은 정상이지만 이별 날짜가 생일보다 앞선다 → 요청 전체가 실패해야 한다
    call(patch(...), token, "{\"name\":\"몽이\",\"passedDate\":\"2014-01-01\"}")
            .andExpect(status().isBadRequest());

    call(get(...), token, null)
            .andExpect(jsonPath("$.name").value("뭉치"));   // 이름도 안 바뀌었다
}
```

### 바꿀 수 없는 필드

`PetUpdateRequest`에는 `speciesCode`와 `status`가 없다.

- **종**: 4단계부터 아바타와 월드가 종에 묶인다. 강아지 월드에 사는 아바타가 갑자기 고양이가 되면 곤란하다. 바꿀 일이 생기면 그때 규칙과 함께 연다.
- **상태**: 이별 날짜에서 계산되는 값이다. 클라이언트가 따로 보내게 하면 "이별 날짜는 있는데 TOGETHER" 같은 모순이 생길 수 있다. 상태를 바꾸는 유일한 통로는 `changePassedDate`다.

## 5. 흔한 함정

1. **엔티티에 setter를 열고 DTO 값을 그대로 복사하기.** `pet.setName(request.name())`을 null 확인 없이 하면, 이름을 안 보낸 요청이 이름을 null로 만든다. DB의 `NOT NULL` 제약에 걸려 500이 난다.
2. **PATCH 요청을 검증 없이 받기.** 등록에만 `@Valid`를 붙이고 수정에는 잊기 쉽다. 등록 때 막은 값(21자 이름)을 수정으로 넣을 수 있게 된다.
3. **요청 값만 검증하기.** "생일 ≤ 입양일"처럼 여러 필드에 걸친 규칙은 기존 값과 합친 뒤에 검사해야 한다.
4. **primitive `boolean`으로 받기.** `boolean clearPassedDate`로 받으면 안 보냈을 때 false가 되어 겉보기엔 괜찮다. 하지만 "안 보냄"과 "false"를 구분할 수 없고, Jackson 설정(`FAIL_ON_NULL_FOR_PRIMITIVES`)에 따라 `null`을 보낼 때 오류가 날 수 있다. 이 프로젝트는 `Boolean`으로 받아 null을 명시적으로 처리했다.

## 6. 대안: JSON Merge Patch와 JSON Patch

표준도 있다.

- **JSON Merge Patch (RFC 7386)**: 보낸 필드만 덮어쓰고, `null`을 보내면 지운다. 우리가 피한 "null = 지움" 방식이다. 안 보냄과 null을 구분하려면 요청을 `JsonNode`로 받아야 한다.
- **JSON Patch (RFC 6902)**: `[{"op":"remove","path":"/passedDate"}]`처럼 연산 목록을 보낸다. 표현력은 가장 좋지만, 앱과 서버 모두 다루기 번거롭다.

지금은 필드가 적고 "지움"이 필요한 칸이 하나뿐이라 플래그 방식이 가장 단순했다. 지울 수 있는 칸이 여러 개로 늘어나면 Merge Patch를 다시 검토한다.

## 직접 해 보기

1. `{"name":"몽이"}`로 PATCH한 뒤 응답에서 생일, 품종, 이별 날짜가 그대로인지 확인하자.
2. `{"breed":""}`를 보내 품종이 지워지는지, `{"passedDate":null}`을 보내면 이별 날짜가 **지워지지 않는지** 확인하자. 두 결과가 다른 이유를 설명해 보자.
3. `PetUpdateRequest.name`의 `@Pattern`을 `@NotBlank`로 바꾸고 `{"breed":"믹스"}`만 보내 보자. 무슨 일이 일어나는가?
4. 생각해 보기: 생일도 "모름"으로 되돌리고 싶다는 요구가 생긴다면, 플래그를 하나 더 둘까, Merge Patch로 바꿀까? 각각의 장단점을 적어 보자.
