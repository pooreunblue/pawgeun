# 02. 소유권 검사와 IDOR: 왜 403이 아니라 404인가

> 이 강의 한 줄 요약: **"로그인했다"와 "이 데이터의 주인이다"는 다른 질문이다. 두 번째 질문을 빠뜨리면, 로그인한 누구나 id만 바꿔서 남의 데이터를 볼 수 있다.**

## 1. 왜 필요한가

2단계의 인증은 "이 요청을 보낸 사람이 회원 42번이다"까지만 알려 준다. 그런데 회원 42번이 이렇게 요청하면 어떻게 될까?

```text
GET /api/pets/7      ← 7번은 회원 99번의 반려동물
```

필터 체인은 통과한다. 로그인은 했으니까. 그다음 서비스가 `petRepository.findById(7)`로 찾아서 돌려주면, **남의 반려동물 정보가 그대로 나간다.** 수정이나 삭제도 마찬가지다.

이것이 **IDOR(Insecure Direct Object Reference, 안전하지 않은 직접 객체 참조)**다. OWASP Top 10의 1위인 "접근 제어 실패(Broken Access Control)"의 대표 사례다. 공격 도구도 필요 없다. 주소창의 숫자만 1씩 바꿔 보면 된다.

### 비유: 호텔 객실 카드키

호텔 정문(필터 체인)은 투숙객이면 누구나 통과시킨다. 그렇다고 아무 방에나 들어갈 수 있으면 안 된다. 그래서 **카드키는 내 방 문만 연다.** 인증은 "투숙객인가", 소유권 검사는 "이 방의 투숙객인가"다.

## 2. 동작 원리: 두 가지 구현 방법

### 방법 A. 꺼낸 다음 주인을 비교한다

```java
Pet pet = petRepository.findById(petId).orElseThrow(PET_NOT_FOUND);   // 404
if (!pet.getMember().getId().equals(memberId)) {
    throw new BusinessException(FORBIDDEN);                           // 403
}
```

직관적이지만 문제가 둘 있다.

1. **존재 여부가 새어 나간다.** 7번은 403, 8번은 404라면 공격자는 "7번 반려동물은 존재한다"는 것을 알게 된다. id를 훑으면 전체 반려동물 수, 등록 속도 같은 정보도 추측할 수 있다.
2. **잊어버리기 쉽다.** 비교하는 `if`를 메서드마다 써야 한다. 새 API를 추가할 때 한 번만 빠뜨려도 구멍이 생긴다.

### 방법 B. 조회 조건에 주인을 넣는다 (선택)

```java
// 개념 예시. 실제 코드는 3절에서 용도별 세 메서드로 나뉜다.
Optional<Pet> findByIdAndMemberId(Long id, Long memberId);
```

```sql
SELECT ... FROM pet WHERE id = ? AND member_id = ?
```

남의 반려동물은 **조회 결과 자체가 비어 있다.** 없는 반려동물과 구분할 방법이 없다. 그래서 둘 다 `PET_NOT_FOUND`(404)다.

비유: 방법 A는 프런트 직원이 "그 방은 있는데, 손님 방이 아니에요"라고 말하는 것이다. 방법 B는 "손님 이름으로 예약된 방 중에 그런 번호는 없습니다"라고 말하는 것이다. 두 번째는 다른 손님의 존재를 전혀 드러내지 않는다.

2단계에서 "없는 이메일"과 "틀린 비밀번호"를 똑같이 `LOGIN_FAILED`로 응답한 것과 같은 원리다. **실패의 이유를 구분해서 알려 주면, 그 구분 자체가 정보가 된다.**

### 403은 언제 쓰나

403(Forbidden)은 "당신이 누군지 알고, 이것이 존재한다는 것도 알려 줘도 되지만, 당신은 할 수 없다"일 때 쓴다. 예를 들어 관리자 메뉴가 있다는 사실은 숨길 필요가 없지만, 일반 회원은 쓸 수 없다. GitHub도 남의 비공개 저장소 주소에 403이 아니라 404를 돌려준다.

## 3. 이 프로젝트의 코드 읽기

```java
// PetService.java
// 반려동물에 접근하는 모든 길은 아래 세 메서드 중 하나를 지난다.
// 남의 반려동물이든 없는 반려동물이든 똑같이 PET_NOT_FOUND다(존재 여부를 숨긴다).

public Pet getOwnedPet(Long memberId, Long petId) {            // 종까지 읽기
    return petRepository.findWithSpeciesByIdAndMemberId(petId, memberId)
            .orElseThrow(() -> new BusinessException(ErrorCode.PET_NOT_FOUND));
}

@Transactional(propagation = Propagation.MANDATORY)
public Pet getOwnedPetForUpdate(Long memberId, Long petId) {   // 잠그고 읽기 (09강)
    return petRepository.findByIdAndMemberIdForUpdate(petId, memberId)
            .orElseThrow(() -> new BusinessException(ErrorCode.PET_NOT_FOUND));
}

public void verifyOwnership(Long memberId, Long petId) {      // 있는지만 확인
    if (!petRepository.existsByIdAndMemberId(petId, memberId)) {
        throw new BusinessException(ErrorCode.PET_NOT_FOUND);
    }
}
```

핵심은 **"한 곳으로 모은다"**는 점이다. 상세 조회, 수정, 삭제, 습관 조회·교체가 모두 이 세 메서드 중 하나로 소유권을 확인한다.

1차 구현에서는 `getOwnedPet` 하나였다. 리뷰를 반영하면서 무엇을 읽느냐에 따라 셋으로 나눴다(01강, 09강). 메서드는 셋이 되었지만 **모두 `PetService` 한 클래스 안에 있고, 조건은 셋 다 `id + memberId`다.** "소유권 규칙이 어디에 있나?"라는 질문의 답은 여전히 한 곳이다. 나누더라도 흩어 놓지는 않는다는 것이 이 정리에서 지킨 선이다.

```java
public PetResponse update(Long memberId, Long petId, PetUpdateRequest request) {
    Pet pet = getOwnedPetForUpdate(memberId, petId);   // ← 소유권 검사(+ 잠금, 09강)
    ...
}

// PetTraitService.java: 다른 서비스도 같은 문을 지난다
public PetTraitsResponse getTraits(Long memberId, Long petId) {
    petService.verifyOwnership(memberId, petId);
    ...
}
```

`PetTraitService`는 `petRepository`를 직접 부르지 않는다. 반려동물이 필요하면 반드시 `PetService`의 소유권 메서드를 부른다. 2차의 사진 기능도 이 문을 지나게 된다.

### 회원 id는 어디서 오나

```java
// PetController.java
public PetResponse detail(@AuthenticationPrincipal Long memberId, @PathVariable Long petId)
```

`memberId`는 **토큰에서만** 꺼낸다. 요청 본문에 `"memberId": 42`를 받거나 `/api/members/42/pets` 같은 주소를 쓰면, 그 값 자체를 공격자가 바꿀 수 있다. 서버가 믿을 수 있는 "누구"는 서명을 검증한 토큰뿐이다(2단계 02강).

### 테스트로 확인하기

```java
// PetApiTest.java
@Test
void 남의_반려동물은_조회_수정_삭제_모두_404로_존재를_숨긴다() {
    ...
    call(get("/api/pets/" + petId), stranger, null)   .andExpect(status().isNotFound());
    call(patch("/api/pets/" + petId), stranger, ...)  .andExpect(status().isNotFound());
    call(delete("/api/pets/" + petId), stranger, null).andExpect(status().isNotFound());
    call(put("/api/pets/" + petId + "/traits"), ...)  .andExpect(status().isNotFound());

    // 정말 없는 id와 응답이 똑같다
    call(get("/api/pets/999999"), stranger, null)     .andExpect(jsonPath("$.code").value("PET_NOT_FOUND"));

    // 주인 쪽 데이터는 그대로다
    call(get("/api/pets/" + petId), owner, null)      .andExpect(jsonPath("$.name").value("뭉치"));
}
```

마지막 확인이 중요하다. "404가 나왔다"만으로는 부족하다. 실패한 수정 요청이 **실제로 아무것도 바꾸지 않았는지**까지 봐야 한다.

## 4. 흔한 함정

1. **목록 API만 막고 상세 API를 잊기.** `GET /api/pets`는 `memberId`로 거르면서, `GET /api/pets/{id}`는 `findById`를 쓰는 경우가 가장 흔하다.
2. **하위 자원을 잊기.** `/api/pets/{petId}/traits`처럼 주소에 부모 id가 들어가는 API에서, 부모의 주인 확인을 빠뜨린다. 습관 자체에는 회원 id가 없으니 더 놓치기 쉽다.
3. **id를 추측하기 어렵게 만들면 된다고 생각하기.** UUID를 쓰면 훑어보기가 어려워질 뿐, 주소가 한 번이라도 새면(공유, 로그, 스크린샷) 막을 수 없다. id 형식은 보안 장치가 아니다. 검사는 항상 해야 한다.
4. **404를 내고도 부수 효과가 남기.** 검사 전에 무언가를 바꾸거나 기록하면 안 된다. 소유권 검사는 메서드의 **첫 줄**에서 한다.

## 5. 대안과 비교

| 방법 | 장점 | 단점 |
| --- | --- | --- |
| 조회 조건에 소유자 포함 (선택) | 단순하고, 존재 여부를 숨기며, 한 곳에 모으기 쉽다 | 소유 규칙이 복잡해지면(가족 공유) 쿼리가 커진다 |
| 꺼낸 뒤 비교 | 직관적이다 | 존재가 새고, 메서드마다 `if`가 필요하다 |
| `@PreAuthorize("@petAuth.canAccess(#petId)")` | 규칙을 어노테이션으로 선언한다 | Spring Security 표현식과 AOP를 알아야 하고, 지금은 과하다 |
| 행 수준 보안(PostgreSQL RLS) | DB가 강제하므로 코드 실수를 막는다 | 커넥션마다 사용자 정보를 넘겨야 하고, 학습 범위를 벗어난다 |

### 가족 공유(F15)가 오면

10단계에서 "같은 반려동물을 가족이 함께 관리"하게 되면, 주인이 한 명이라는 전제가 깨진다. 그때는 `PetService`의 소유권 메서드 세 개의 조회 조건만 "주인이거나 가족 구성원인가"로 바꾸면 된다. 검사를 한 곳에 모아 둔 이유가 여기에 있다.

## 직접 해 보기

1. `PetService.getOwnedPet`의 조회를 잠깐 `petRepository.findById(petId)`로 바꾸고 `PetApiTest`를 돌려 보자. 어떤 테스트가 실패하는가? 실패 메시지를 읽고 원래대로 되돌리자.
2. 회원 두 명으로 각각 로그인해 `curl`로 서로의 반려동물 id를 조회해 보자. 없는 id(999999)와 응답 본문이 완전히 같은지 비교하자.
3. 생각해 보기: 2차에서 `DELETE /api/photos/{photoId}`를 만든다. 사진 테이블에는 회원 id가 없고 `pet_id`만 있다. 소유권은 어떻게 확인해야 할까?
