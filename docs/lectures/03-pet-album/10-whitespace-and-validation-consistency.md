# 10. "공백"의 정의가 둘일 때: 검증과 저장이 어긋나는 구멍

> 이 강의 한 줄 요약: **같은 규칙("공백만 있으면 안 된다")을 두 곳에서 서로 다른 도구로 확인하면, 두 도구의 정의 차이만큼 구멍이 생긴다. 규칙은 하나의 정의로 맞추고, 마지막 방어선은 데이터를 저장하는 쪽(엔티티)에 둔다.**

이 강의는 PR #8의 자동 리뷰(Gemini)가 찾아낸 실제 버그를 다룬다. 1차 구현에는 `공백만_있는_이름으로는_수정할_수_없다` 테스트가 있었고 통과하고 있었다. 테스트는 `"   "`(ASCII 공백 세 칸)만 보냈다.

## 1. 무엇이 문제였나

반려동물 이름을 수정할 때 전각 공백 한 칸(`"　"`, U+3000)만 보내면 이렇게 됐다.

```text
PATCH /api/pets/1   {"name":"\u3000"}

① @Pattern("(?s).*\\S.*")  → U+3000은 \S("공백이 아닌 글자")다 → 통과
② Pet.update: name.strip()  → U+3000은 공백이다 → 지움 → ""
③ 커밋                       → name = "" 저장
```

`name` 칸은 `nullable = false`지만, 빈 문자열은 null이 아니라 DB도 막지 않는다. 결과는 **이름이 보이지 않는 반려동물**이다. 목록 화면에 빈 칸이 생기고, 7단계 대화 프롬프트에는 "이름: (빈칸)"이 들어간다.

전각 공백은 일부러 찾아 넣어야 하는 특수 문자가 아니다. 한글 입력기의 전각 모드나, 일본어·중국어 문서에서 복사한 텍스트에 흔히 섞여 있다.

### 비유: 두 명의 검수원

공장에 검수원이 두 명 있다. 입구 검수원(DTO 검증)은 "상자가 비어 있으면 돌려보낸다"는 규칙을 받았다. 포장 담당(엔티티)은 "상자의 **포장재**를 걷어 내고 내용물만 창고에 넣는다"는 규칙을 받았다.

문제는 두 사람이 "포장재"를 다르게 알고 있었다는 점이다. 입구 검수원은 신문지만 포장재로 알았다. 그래서 **뽁뽁이**만 가득 든 상자를 "내용물이 있다"며 통과시켰다. 포장 담당은 뽁뽁이도 포장재로 알아서 걷어 냈다. 창고에는 **빈 상자**가 들어갔다. 두 사람 모두 자기 규칙대로 일했는데, 합쳐 보니 빈 상자가 들어간 것이다.

## 2. 동작 원리: Java에는 "공백"의 정의가 여러 개 있다

### 각 도구가 공백으로 보는 것

| 도구 | 공백의 정의 |
| --- | --- |
| `String.trim()` | 코드가 U+0020 **이하**인 모든 문자(스페이스, 탭, 줄바꿈과 제어 문자 U+0000~U+001F) |
| `String.strip()`, `String.isBlank()` | `Character.isWhitespace`가 참인 문자. 유니코드 공백 범주(Zs, Zl, Zp)에서 줄바꿈 없는 공백(U+00A0 등)을 뺀 것과, 탭·줄바꿈·U+001C~U+001F |
| 정규식 `\s` (기본) | ASCII 공백 6개뿐: `[ \t\n\x0B\f\r]` |
| 정규식 `\s` + `U` 플래그 | 유니코드의 White_Space 속성 |
| 정규식 `\p{javaWhitespace}` | `Character.isWhitespace`와 **정확히 같다** |

`\S`, `\P{javaWhitespace}`처럼 대문자로 쓰면 "그 정의의 공백이 **아닌** 문자"가 된다.

### 실제로 돌려 본 결과

문자 하나만 든 문자열로 각 도구를 확인했다(JDK로 직접 실행). "통과"는 `(?s).*X.*` 정규식에 맞았다는 뜻, 즉 "공백이 아닌 글자가 있다"고 판정했다는 뜻이다.

| 문자 | `trim()` 후 빈 문자열? | `isBlank()` | 예전 `\S` 통과 | `(?U)\S` 통과 | `\P{javaWhitespace}` 통과 |
| --- | --- | --- | --- | --- | --- |
| U+0020 스페이스 | 예 | 예 | 아니오 | 아니오 | 아니오 |
| U+0009 탭 | 예 | 예 | 아니오 | 아니오 | 아니오 |
| **U+3000 전각 공백** | 아니오 | **예** | **통과** | 아니오 | 아니오 |
| U+00A0 줄바꿈 없는 공백 | 아니오 | 아니오 | 통과 | 아니오 | 통과 |
| U+001C 파일 구분 문자 | 예 | **예** | 통과 | **통과** | 아니오 |
| U+200B 폭 없는 공백 | 아니오 | 아니오 | 통과 | 통과 | 통과 |
| U+0000 NUL | 예 | 아니오 | 통과 | 통과 | 통과 |

표에서 중요한 것은 `isBlank()` 열과 정규식 열이 **얼마나 일치하는가**다. 엔티티는 `strip()`으로 깎으므로, `isBlank()`가 "예"인 문자는 깎이고 나면 사라진다. 그런 문자가 정규식을 "통과"하면 빈 문자열이 저장된다.

- **예전 `\S`**: U+3000, U+001C에서 어긋난다. 리뷰가 찾은 버그다.
- **리뷰가 제안한 `(?U)\S`**: U+3000은 막지만 U+001C에서 여전히 어긋난다. 정의가 여전히 두 개다.
- **`\P{javaWhitespace}` (선택)**: 모든 줄에서 `isBlank()`의 반대와 정확히 일치한다. 같은 정의를 쓰니 어긋날 수가 없다.

### `@NotBlank`는 괜찮았나

등록 요청(`PetCreateRequest`)의 이름과 습관 내용(`PetTraitsRequest`)은 `@NotBlank`를 쓴다. 이 프로젝트가 쓰는 Hibernate Validator 9.1.5의 `@NotBlank` 구현을 직접 열어 보면 이렇다.

```java
// NotBlankValidator.java (Hibernate Validator 9.1.5)
return !charSequence.toString().isBlank();
```

`isBlank()`는 `strip()`과 같은 정의다. 그래서 등록과 습관 내용에는 이 구멍이 없었다. 다만 이 사실은 **라이브러리 구현에 기대고 있다.** 구현은 버전에 따라 바뀔 수 있다. 그래서 "아마 괜찮겠지"가 아니라 소스를 열어 확인했고, 아래 3절의 엔티티 검사로 라이브러리와 상관없이 지켜지게 했다.

## 3. 이 프로젝트의 코드 읽기

### 1차 방어선: 요청 DTO

```java
// PetUpdateRequest.java
// @NotBlank는 null도 거부하므로 쓸 수 없다. "보냈다면 공백만은 안 된다"를 정규식으로 표현한다.
// \P{javaWhitespace}는 Character.isWhitespace가 아닌 글자다. Pet이 쓰는 strip()과 공백 정의가 같다.
@Size(max = 20) @Pattern(regexp = "(?s).*\\P{javaWhitespace}.*", message = "공백만으로는 이름을 지을 수 없습니다.")
String name,
```

PATCH에서 `@NotBlank`를 못 쓰는 이유는 03강에서 봤다(null은 "안 바꿈"이라는 정상적인 뜻이다). 그래서 정규식을 쓰되, 정규식이 쓰는 공백의 정의를 엔티티와 맞췄다.

### 최종 방어선: 엔티티

```java
// global/validation/DomainPreconditions.java
public static String requireText(String value, String field) {
    if (value == null || value.isBlank()) {
        throw new BusinessException(ErrorCode.INVALID_INPUT, field + "는 비어 있을 수 없습니다.");
    }
    return value.strip();
}

public static String requireMaxLength(String value, String field, int max) {
    if (value != null && value.length() > max) {
        throw new BusinessException(ErrorCode.INVALID_INPUT, field + "는 " + max + "자를 넘을 수 없습니다.");
    }
    return value;
}

// Pet.java: 생성자와 update에서
this.name = DomainPreconditions.requireMaxLength(
        DomainPreconditions.requireText(name, "name"), "name", NAME_MAX_LENGTH);

// PetTrait.java
this.content = DomainPreconditions.requireMaxLength(
        DomainPreconditions.requireText(content, "content"), "content", MAX_CONTENT_LENGTH);
```

"비어 있는지 확인"(`isBlank`)과 "깎기"(`strip`)가 **한 메서드 안에서, 같은 정의로** 일어난다. 이 메서드를 거친 값은 절대 빈 문자열일 수 없다. 이것이 엔티티의 **불변식(invariant)**이다. 누가 어떤 경로로 엔티티를 만들든 항상 참인 성질이다.

**null 검사도 같은 자리에 있다 (세 번째 리뷰 반영).** `DomainPreconditions.requireNonNull(value, field)`는 null이면 400 `INVALID_INPUT`과 "field는 비어 있을 수 없습니다."를 던진다. 다만 모든 필수 값에 쓰지는 않는다. 값이 **어디서 오는지**에 따라 나눴다.

| 값 | 어디서 오나 | 검사 | null일 때 |
| --- | --- | --- | --- |
| `PetTrait.category` | 클라이언트 입력(DTO의 `@NotNull`이 1차 방어선) | `DomainPreconditions.requireNonNull` | 400 `INVALID_INPUT` |
| `Pet.member`, `Pet.species`, `PetTrait.pet` | 서버가 조회해서 넣는다 | `Objects.requireNonNull` | `NullPointerException` → 500과 오류 로그 |

서버가 넣는 값이 null이면 클라이언트가 아니라 **서버 버그**다. 이것을 400으로 바꾸면 "당신 입력이 잘못되었다"고 클라이언트 탓을 하게 되고, `BusinessException`은 오류 로그를 남기지 않으므로 버그가 조용히 묻힌다. 리뷰는 모두 400을 권했지만 이렇게 나눈 이유다.

### 공통 유틸로 옮긴 이유 (2차 리뷰 반영)

처음에는 `requireText`가 `Pet` 안에 있었고, `PetTrait`이 `Pet.requireText(...)`를 불러 썼다. 습관 엔티티가 반려동물 엔티티의 메서드를 빌려 쓰니 두 엔티티가 서로 얽혔다. 그리고 규칙은 반려동물과 아무 상관이 없는 "문자열 값 규칙"이다. 2차의 사진 설명, 앨범 제목도 같은 규칙을 쓸 것이다. 그래서 어느 모듈에도 속하지 않는 `global.validation.DomainPreconditions`로 옮겼다. `global.exception`이 의존 방향의 맨 아래라서 `BusinessException`을 쓰기에도 맞다.

### 길이도 엔티티가 확인한다

같은 원칙("DTO를 거치지 않는 경로에서도 지켜진다")을 길이에도 적용했다. 이름(20자), 품종(30자), 습관 내용(200자)이다. 처음 구현에서는 공백만 엔티티가 지키고 길이는 DTO의 `@Size`에만 있었는데, 원칙을 한쪽에만 적용한 셈이었다. 길이가 넘는 값이 DTO를 우회해 들어오면 DB 컬럼 길이에 걸려 500이 났을 것이다.

길이 숫자는 한 곳에 둔다. `Pet.NAME_MAX_LENGTH`, `Pet.BREED_MAX_LENGTH`, `PetTrait.MAX_CONTENT_LENGTH`를 **DTO의 `@Size`, 엔티티의 `@Column(length)`, 엔티티 검사가 모두 같은 상수로** 쓴다. 숫자를 세 곳에 따로 적으면 한 곳만 고쳐서 어긋난다.

길이는 `strip()` 뒤의 값으로 센다. DTO의 `@Size`는 원문 길이라서 앞뒤 공백이 많으면 DTO에서 먼저 걸리지만, 엔티티는 더 관대하다. 반대로는 어긋나지 않으므로 문제없다(DB에는 깎은 값이 저장된다).

개수(습관 최대 30개)는 엔티티가 아니라 `PetTraitService.replaceTraits`가 확인한다. 엔티티는 한 줄씩만 알고, 목록 전체는 목록을 다루는 쪽이 안다. 이 검사는 반려동물 행을 잠그기 **전에** 한다. 어차피 거절할 요청이 열쇠를 기다리며 다른 요청을 막을 이유가 없다.

### 제어 문자도 막는다 (4회차 리뷰 반영)

공백만 막아서는 부족하다. 이름이 `"코코\n두번째"`나 `"코코\t"`면 화면 한 줄이 깨지고, 로그에 한 줄이 두 줄로 찍혀 가짜 로그 줄을 끼워 넣을 수 있다(로그 위조). 7단계에서 이름을 대화 프롬프트에 넣을 때도 문장 구조가 오염된다. 그래서 이름과 품종에서 **제어 문자**를 거부한다.

문자 범위는 세 가지를 비교했다.

| 범위 | 막는 것 | 평가 |
| --- | --- | --- |
| `\p{Cntrl}` | ASCII 제어 문자(0x00~0x1F, 0x7F)만 | `\u0085`(NEL, 줄바꿈 역할) 같은 C1 제어 문자를 놓친다 |
| **`\p{Cc}` (선택)** | **Unicode 제어 문자 전체. 줄바꿈, 탭, 널, C1** | 이름에 쓸 이유가 없는 문자만 막는다 |
| `\p{javaWhitespace}` 전부 | 일반 공백과 전각 공백까지 | "코코 두번째" 같은 이름이 막혀 과하다 |

두 곳에서 같은 범위를 쓴다. DTO는 `@Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS)`(`[^\p{Cc}]*`), 엔티티는 `DomainPreconditions.requireNoControlChars`(`Character.isISOControl`)다. 앞서 본 "두 검수원" 문제를 되풀이하지 않으려고, 정규식 상수를 한 번만 두고(처음에는 `Pet`, 닉네임이 쓰게 되면서 `DomainPreconditions.NO_CONTROL_CHARS`로 옮겼다) 주석으로 엔티티 검사와 같은 범위임을 적었다. 부정 문자 클래스(`[^...]`)는 줄바꿈과도 매치되므로 `(?s)`가 필요 없다(03강).

- 검사는 `strip()` **전의 원본**에 한다. 끝에 붙은 `"코코\n"`도 거절해서 DTO와 엔티티의 판단이 같다.
- 응답 메시지에 입력값을 되돌려 넣지 않는다. 제어 문자가 응답이나 로그에 다시 섞이는 것을 막는다.
- 습관 내용(`PetTrait.content`)은 4회차에는 막지 않았지만 7회차에 같은 규칙을 적용했다(아래 "습관 내용도 막는다").
- 5절 함정 5번의 제로폭 문자(`U+200B`)는 `Cc`가 아니라 여전히 통과한다.

### 습관 내용도 막는다 (7회차 리뷰 반영)

처음에는 "여러 줄이 정당할 수 있다"며 습관 내용을 열어 두었다. 그런데 **널 문자(`\u0000`)는 PostgreSQL 텍스트 컬럼에 저장할 수 없다.** 검증이 없을 때 `{"content":"\u0000"}`를 보내면 PostgreSQL 17에서 `ERROR: invalid byte sequence for encoding "UTF8": 0x00`이 나고 응답은 500이었다(H2는 통과해서 테스트로는 보이지 않는다. 이 오류는 PostgreSQL로 돌려 보고서야 확인했다). 그래서 이름과 같은 규칙(`DomainPreconditions.NO_CONTROL_CHARS`와 `requireNoControlChars`)을 `PetTraitsRequest.Item.content`와 `PetTrait` 생성자에 적용했다.

여러 줄이 필요한 경우는 일단 막는다. **허용 범위를 넓히는 것은 기존 데이터를 깨지 않지만, 좁히는 것은 이미 저장된 값과 충돌한다.** 7단계에서 여러 줄이 정말 필요해지면 그때 `PetTrait`만 완화한다.

같은 회차에 종 코드(`speciesCode`)에도 길이 제한을 두었다. `Species.CODE_MAX_LENGTH`(20)를 컬럼 길이와 DTO의 `@Size`가 함께 쓴다. 이전에는 긴 코드를 보내면 404 `SPECIES_NOT_FOUND`였고, 지금은 검증 단계의 400이다.

### 종 코드에서 한 번 더 나온 같은 구멍 (8회차 리뷰 반영)

7회차에 종 코드에는 길이 제한만 붙이고 제어 문자 검사를 빠뜨렸다. `strip()`은 공백만 지우므로 `"DOG\u0000"`은 `@NotBlank`와 `@Size`를 통과하고 `findByCode`의 검색 조건 파라미터로 PostgreSQL에 간다. PostgreSQL 17에서 `{"speciesCode":"DOG\u0000"}`는 검증 없이 `invalid byte sequence for encoding "UTF8": 0x00`과 500이었다(H2에서는 404 `SPECIES_NOT_FOUND`로 보여서 숨는다).

고친 방법은 이름·품종·습관과 같은 두 겹이다. DTO `@Pattern(regexp = DomainPreconditions.NO_CONTROL_CHARS)`가 요청 단계에서 400으로 막고, `Species.normalizeCode`가 `requireNoControlChars`를 먼저 부른다. 등록(조회)과 `Species` 생성자가 모두 `normalizeCode`를 거치므로 한 곳을 막으면 두 경로가 막힌다.

교훈: **규칙을 한 곳에 만들어도, 새 입력 필드에 붙이는 일은 사람이 한다.** 문자열을 받는 필드를 추가할 때마다 "제어 문자 검사가 붙었는가"를 점검 항목으로 삼는다. 2차의 사진 설명, 앨범 제목도 같다.

### 같이 고친 두 가지

- `Pet`의 `today`가 null이면 `validateDates` 첫 줄의 `Objects.requireNonNull(today, "today")`가 `NullPointerException("today")`를 낸다. `today`는 서버가 넣는 값이라 회원·종과 같은 이유로 500이 맞다. 예전에는 `date.isAfter(null)`에서 원인 이름 없이 터졌다.
- `BusinessException(ErrorCode, String)`에 null·빈·공백 메시지가 오면 오류 코드의 기본 메시지를 쓴다. 응답 `{code, message}`의 `message`가 빈 채로 나가지 않게 하는 안전장치다.

### 검증에 실패한 엔티티는 바뀌지 않는다 (5회차 리뷰 반영)

불변식을 지키는 또 하나의 방법은 **실패했을 때 상태를 건드리지 않는 것**이다. `Pet.update`는 새 값을 지역 변수로 계산하고 날짜 검증까지 통과한 뒤에만 필드에 대입한다(03강). `PetTest.수정이_검증에_실패하면_객체는_하나도_바뀌지_않는다`가 이름·품종은 정상이고 날짜만 위반인 경우, 이름은 정상이고 품종이 위반인 경우에 객체가 호출 전 그대로임을 확인한다. 롤백은 DB를 지켜 줄 뿐 메모리의 객체는 지켜 주지 않는다.

### 왜 두 곳 모두 두나

| | DTO 검증 | 엔티티 검사 |
| --- | --- | --- |
| 언제 | 요청이 컨트롤러에 들어올 때 | 엔티티를 만들거나 바꿀 때 |
| 막는 범위 | HTTP 요청만 | 모든 경로(다른 서비스, 배치, 테스트, 2차의 새 API) |
| 실패 응답 | 400, Bean Validation 메시지 | 400, `BusinessException` 메시지 |
| 역할 | 빨리, 친절하게 거절 | 무슨 일이 있어도 깨지지 않게 |

DTO 검증만 있으면 1절처럼 정의가 어긋났을 때 뚫린다. 엔티티 검사만 있어도 동작은 하지만, 요청 형식만 보고 "이름은 비어 있으면 안 된다"를 알 수 없다. 두 겹을 두되, **최종 판단은 엔티티가 한다.** 실제로 이번 수정 뒤에는 DTO 정규식을 실수로 예전으로 되돌려도 엔티티 검사가 400을 낸다.

### 검증이 막았는지, 엔티티가 막았는지 증명하기

등록(`PetCreateRequest`)과 습관(`PetTraitsRequest`)의 `@NotBlank`는 앞에서 소스를 열어 괜찮다고 확인했다. 그런데 2차 리뷰에서 같은 지적이 다시 왔다("`@NotBlank`가 전각 공백을 통과시킨다"). 소스 인용만으로는 같은 말이 반복된다. 그래서 테스트로 남겼다.

```java
// PetApiTest.java
call(post("/api/pets"), token, "{\"name\":\"\\u3000\",\"speciesCode\":\"DOG\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value(startsWith("name: ")));     // 검증이 막았다
```

이 프로젝트의 오류 응답은 `code`와 `message` 하나뿐이다(별도의 필드 오류 목록은 없다). 그래서 "어디서 막혔는가"는 **메시지 모양**으로 구분한다. Bean Validation(`@NotBlank` 등)이 막으면 `GlobalExceptionHandler.handleValidation`이 `필드: 메시지`로 만들고, 엔티티까지 가서 막히면 `BusinessException`의 `필드는 비어 있을 수 없습니다.`가 나간다. 앞쪽 모양이면 엔티티까지 가지 않았다는 증거다. 라이브러리가 판정 방식을 바꾸면 이 테스트가 먼저 알려 준다.

### 테스트

```java
// PetTest.java
@Test
void 공백만_있는_이름은_유니코드_공백이라도_거부한다() {
    assertThatThrownBy(() -> new Pet(null, DOG, "\u3000", null, null, null, null, TODAY))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("name");

    Pet pet = pet(null, null, null);
    assertThatThrownBy(() -> pet.update("\u3000 \t", null, null, null, null, false, TODAY))
            .isInstanceOf(BusinessException.class);
    assertThat(pet.getName()).isEqualTo("뭉치");   // 실패한 수정은 이름을 건드리지 않았다
}

// PetApiTest.java
@Test
void 전각_공백만_있는_이름으로도_수정할_수_없다() {
    call(patch("/api/pets/" + petId), token, "{\"name\":\"\\u3000\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    call(get("/api/pets/" + petId), token, null)
            .andExpect(jsonPath("$.name").value("뭉치"));
}
```

API 테스트의 `"\\u3000"`은 Java 문자열 안에 `\u3000`이라는 **여섯 글자**를 넣는다. 서버에 도착한 JSON을 Jackson이 읽으면서 전각 공백 한 글자로 바꾼다. 실제 앱이 보내는 모양 그대로다.

## 4. 흔한 함정

1. **ASCII 공백으로만 테스트하기.** 1차 테스트는 `"   "`만 보냈다. 경계값(08강)은 숫자에만 있는 것이 아니다. 문자열 검증이라면 전각 공백, 탭, 줄바꿈, 이모지, 조합형 한글 같은 "가장자리 문자"를 함께 시험한다.
2. **`trim()`과 `strip()`을 섞어 쓰기.** `trim()`은 Java 1.0 시절의 정의(U+0020 이하)를 쓴다. 전각 공백을 지우지 못하고, 반대로 NUL 같은 제어 문자는 지운다. 새 코드에서는 `strip()`/`isBlank()`로 통일한다. 이 프로젝트의 엔티티는 모두 `strip()` 계열을 쓴다. (2단계의 `MemberService.normalizeEmail`은 `trim()`을 쓴다. 이메일은 `@Email` 검증이 따로 형식을 막으므로 여기서는 다루지 않았다.)
3. **검증 규칙을 DTO에만 두기.** 2차에서 사진 설명을 받는 새 API를 만들며 DTO에 검증을 빠뜨리면, 엔티티에 불변식이 없을 때 그대로 뚫린다.
4. **라이브러리의 판정을 짐작하기.** "`@NotBlank`도 같은 문제가 있을 것"이라는 추측은 틀렸다(이 강의를 쓰기 전 리뷰 해설에서 실제로 틀렸고, 2차 리뷰에서도 같은 추측이 반복되었다). 판정 기준이 중요하면 구현을 열어 보거나 테스트로 확인하고, 확인한 결과는 **테스트로 남긴다.**
5. **보이지 않는 글자.** U+200B(폭 없는 공백)와 U+00A0(줄바꿈 없는 공백)은 `Character.isWhitespace`가 공백으로 보지 않는다. 그래서 `"\u200B"`라는 이름은 지금도 저장된다. 정의는 일관되므로 빈 문자열은 아니지만, 화면에서는 빈 이름처럼 보인다. 지금은 범위 밖으로 두었다. 필요해지면 "보이는 글자가 하나 이상"이라는 별도 규칙(예: 유니코드 범주 검사)을 엔티티에 더한다.

## 5. 대안과 비교

| 방법 | 장점 | 단점 |
| --- | --- | --- |
| `(?U)\S` (리뷰 제안) | 한 글자만 고치면 된다. 대부분의 유니코드 공백을 막는다 | `strip()`과 정의가 달라 U+001C 같은 틈이 남는다 |
| **`\P{javaWhitespace}` + 엔티티 검사 (선택)** | DTO와 엔티티가 같은 정의를 쓴다. 엔티티가 최종 방어선이 된다 | 정규식이 낯설다. 주석으로 이유를 남겼다 |
| 커스텀 제약 `@NullOrNotBlank` | `isBlank()`를 그대로 써서 정의가 하나로 모인다. 의미가 이름에 드러난다 | 어노테이션과 검증기 클래스를 만들어야 한다. 쓰는 곳이 한 곳뿐이라 지금은 과하다 |
| DTO 검증을 없애고 엔티티만 | 규칙이 한 곳뿐이다 | 요청 형식만 보고 규칙을 알 수 없고, Bean Validation의 필드별 오류 정보가 사라진다 |
| 요청이 들어올 때 정규화(`strip`) 후 `@NotBlank` | 저장값과 검증값이 같다 | Jackson 역직렬화나 별도 필터를 손봐야 해서 흐름이 숨는다 |

선택의 원칙은 하나다. **같은 규칙에는 같은 정의를 쓴다.** 정의를 하나로 맞추면 "두 검수원" 문제가 생기지 않는다. 그다음 최종 판단을 저장 직전의 엔티티에 두면, 정의가 언젠가 다시 어긋나더라도 빈 값은 저장되지 않는다.

## 직접 해 보기

0. `DomainPreconditions.NO_CONTROL_CHARS`를 `".*"`로 바꾸고 `PetApiTest.이름과_품종에_제어_문자가_있으면_...`를 돌려 보자. 메시지가 `"name: ..."`가 아니라 `"name에는 ..."` 모양으로 바뀌며 실패한다. 엔티티 검사가 대신 막았다는 증거다. 되돌리자.

1. `PetUpdateRequest`의 정규식을 예전 `(?s).*\\S.*`로 되돌리고 `PetApiTest.전각_공백만_있는_이름으로도_수정할_수_없다`를 돌려 보자. 그래도 통과한다. 왜 그런가? 응답 본문의 `message`는 어떻게 달라지는가? 되돌리자.
2. 1번 상태에서 `Pet`의 `normalizeName`이 쓰는 `DomainPreconditions.requireText`도 예전 `name.strip()`으로 되돌려 보자. 이번에는 어떻게 되는가? 1차 구현이 정확히 이 상태였다. 되돌리자.
3. `jshell`에서 `"\u3000".trim().isEmpty()`, `"\u3000".isBlank()`, `"\u001C".isBlank()`, `"\u200B".isBlank()`를 확인해 보자. 결과를 2절의 표와 비교하자.
4. `PetApiTest.전각_공백만_있는_이름으로_등록하면_검증_단계에서_막는다`의 `@NotBlank`를 잠시 지우고 돌려 보자. 응답 메시지가 어떻게 바뀌는가? 어느 방어선이 대신 막았는가?
5. 생각해 보기: 2차에서 사진에 "설명"(선택 입력, 최대 500자)을 붙인다면, 빈 설명은 어떻게 다뤄야 할까? 품종(`blankToNull` 후 `requireMaxLength`)과 이름(`requireText`) 중 어느 쪽 규칙이 맞을까? 길이 상수는 어디에 둘까?
