# 07. 변경 감지와 일괄 삭제: 작업대 위 서류와 창고 원본

> 이 강의 한 줄 요약: **JPA는 트랜잭션 동안 엔티티를 "작업대(영속성 컨텍스트)"에 올려 두고, 바뀐 것을 커밋 때 모아서 DB에 반영한다. 일괄 삭제(`@Modifying` 쿼리)는 이 작업대를 건너뛰고 창고(DB)에 바로 간다. 둘의 차이를 모르면 작업대와 창고가 어긋난다.**

## 1. 왜 필요한가

3단계에는 "고치기"와 "여러 개 지우기"가 처음 나온다.

- 반려동물 수정(PATCH): 엔티티 값을 바꾼다. `save`를 부르지 않는다.
- 습관 전체 교체(PUT): 기존 습관을 모두 지우고 새로 넣는다.
- 반려동물 삭제와 탈퇴: 딸린 습관까지 한꺼번에 지운다.

이 코드들이 왜 그렇게 생겼는지 알려면 영속성 컨텍스트를 이해해야 한다.

## 2. 영속성 컨텍스트: 작업대

### 비유

도서관 직원이 책(엔티티)을 고칠 때, 창고(DB)에서 책을 꺼내 **작업대**에 올려 둔다. 작업대에서 표지를 고치고 쪽을 바꾼다. 퇴근할 때(커밋) 직원은 작업대 위의 책을 보며 "꺼낼 때와 달라진 책"만 골라 창고의 원본을 고쳐 놓는다.

- 작업대 = 영속성 컨텍스트(1차 캐시)
- 꺼낼 때 찍어 둔 사진 = 스냅샷
- 퇴근 때 비교해서 고치기 = 변경 감지(dirty checking) + flush

### 변경 감지로 수정하기

```java
// PetService.java
/** 변경 감지(dirty checking): 엔티티 값만 바꾸면 커밋 때 UPDATE가 나간다. save를 부르지 않는다. */
@Transactional
public PetResponse update(Long memberId, Long petId, PetUpdateRequest request) {
    Pet pet = getOwnedPetForUpdate(memberId, petId);   // ① 잠그고 꺼내서 작업대에 올림 (스냅샷 저장, 잠금은 09강)
    pet.update(...);                          // ② 작업대 위에서 값 변경
    return PetResponse.from(pet);             //    응답은 작업대 위의 (바뀐) 엔티티로 만든다
}                                             // ③ 커밋 직전 flush: 스냅샷과 비교 → UPDATE pet SET ...
```

`petRepository.save(pet)`를 다시 부를 필요가 없다. 불러도 동작은 같지만(이미 작업대에 있는 엔티티라서 아무 일도 하지 않는다), "save를 불러야 저장된다"고 오해하게 만든다.

이 동작은 **쓰기 트랜잭션 안에서만** 일어난다.

- 트랜잭션이 아예 없으면 ①에서 꺼낸 엔티티는 바로 작업대에서 내려온다(준영속). 그 뒤에 값을 바꿔도 아무도 비교하지 않는다.
- **읽기 전용 트랜잭션**(`readOnly = true`)이면 작업대는 있지만, 퇴근할 때 비교하고 고치는 일(flush)을 하지 않는다. 스프링이 Hibernate에게 "이 트랜잭션은 flush하지 마"라고 알리기 때문이다.

`PetService`는 클래스에 `@Transactional(readOnly = true)`가 붙어 있다. 그래서 `update` 메서드의 `@Transactional`을 지우면 트랜잭션이 없어지는 것이 아니라 **클래스의 읽기 전용 트랜잭션이 적용된다.** 결과는 똑같이 "저장되지 않음"이다. 실제로 지워 보면 PATCH 응답에는 바뀐 값이 보이는데(메모리의 엔티티로 응답을 만드니까), 다시 GET하면 예전 값이 나온다. 이 실수는 PATCH 응답만 확인하는 테스트로는 잡을 수 없어서, `PetApiTest`는 수정 후 **다시 조회해서** 확인한다(08강).

## 3. 일괄 삭제: 작업대를 건너뛰는 지시

### Spring Data의 이름 기반 삭제

```java
void deleteByPetId(Long petId);     // @Query 없이 이름만으로
```

이렇게 쓰면 Spring Data가 다음처럼 동작한다.

```text
SELECT * FROM pet_trait WHERE pet_id = ?     ← 먼저 전부 꺼내서 작업대에 올리고
DELETE FROM pet_trait WHERE id = ?           ← 하나씩 지운다 (30개면 30번)
DELETE FROM pet_trait WHERE id = ?
...
```

엔티티마다 삭제 전후 콜백(`@PreRemove`)이나 cascade를 지키려고 이렇게 한다. 습관 30개면 SELECT 1번에 DELETE 30번이다.

### @Modifying 쿼리 (선택)

```java
// PetTraitRepository.java
@Modifying
@Query("delete from PetTrait t where t.pet.id = :petId")
int deleteAllByPetId(@Param("petId") Long petId);
```

```text
DELETE FROM pet_trait WHERE pet_id = ?       ← 한 번에 끝
```

DB에 직접 "이 조건에 맞는 행을 지워라"라고 지시한다. 빠르고 쿼리 수가 예측 가능하다. 대신 **작업대를 거치지 않는다.**

### 작업대를 건너뛰면 생기는 일

```java
List<PetTrait> before = petTraitRepository.findAllByPetIdOrderByIdAsc(petId);  // 작업대에 습관 3개
petTraitRepository.deleteAllByPetId(petId);                                     // 창고에서 3개 삭제
// 작업대에는 아직 습관 3개가 그대로 있다!
petTraitRepository.findById(before.get(0).getId());   // 작업대에서 꺼내 줌 → 이미 지워진 습관이 보인다
```

창고 원본은 지웠는데, 작업대 위의 책은 그대로 남아 있는 상황이다. 그래서 이 프로젝트는 규칙을 하나 정했다.

```java
/**
 * 일괄 삭제는 영속성 컨텍스트(1차 캐시)를 거치지 않고 DB에 바로 DELETE를 보낸다.
 * 그래서 이 메서드를 부르기 전에 같은 트랜잭션에서 PetTrait을 읽어 두지 않는다(읽어 두면 캐시와 DB가 어긋난다).
 */
```

실제로 `PetTraitService.replaceTraits`는 반려동물만 읽고, 기존 습관은 읽지 않은 채 지운다.

```java
@Transactional
public PetTraitsResponse replaceTraits(Long memberId, Long petId, List<PetTraitsRequest.Item> items) {
    Pet pet = petService.getOwnedPetForUpdate(memberId, petId);  // 반려동물만 작업대에 (행 잠금, 09강)
    petTraitRepository.deleteAllByPetId(pet.getId());            // 습관은 읽지 않고 창고에서 바로 삭제
    List<PetTrait> traits = items.stream()
            .map(item -> new PetTrait(pet, item.category(), item.content()))
            .toList();
    return PetTraitsResponse.from(petTraitRepository.saveAll(traits));  // 새 습관 저장
}
```

"지우고 다시 쓰기"에는 이 강의의 작업대 문제와 별개로 **동시에 두 요청이 들어오는 문제**가 하나 더 있다. 그래서 반려동물을 꺼낼 때 행을 잠근다. 왜 잠그지 않으면 습관이 두 배로 저장되는지는 09강에서 다룬다.

이 규칙을 지키기 어려운 상황이 오면 `@Modifying(clearAutomatically = true)`로 쿼리 후 작업대를 비울 수 있다. 다만 그러면 이미 꺼내 둔 `pet`도 작업대에서 내려가서(준영속), 그 뒤의 변경 감지가 동작하지 않는다. 그래서 지금은 쓰지 않았다.

## 4. 실행 순서: 코드 순서와 SQL 순서는 다를 수 있다

```java
// PetService.delete
petTraitRepository.deleteAllByPetId(pet.getId());   // 즉시 실행: DELETE FROM pet_trait ...
petRepository.delete(pet);                          // 예약만 함: 작업대에 "삭제 예정" 표시
// 커밋 직전 flush: DELETE FROM pet WHERE id = ?
```

| 종류 | SQL이 나가는 때 |
| --- | --- |
| `@Modifying` 쿼리 | 호출 **즉시** |
| `repository.delete(엔티티)` | flush 때 (보통 커밋 직전) |
| 엔티티 값 변경 | flush 때 |
| `save(새 엔티티)` + IDENTITY | 호출 **즉시** (DB가 id를 만들어 줘야 하므로. 2단계 05강) |

05강의 탈퇴에서 코드 순서를 바꿔도 통과하는 이유가 이 표에 있다. 회원 `delete`는 flush까지 미뤄지고, 리스너의 `@Modifying` 쿼리는 즉시 나가므로, DB 입장에서는 항상 자식이 먼저 지워진다.

### saveAll은 한 번에 넣지 않는다

`saveAll(traits)`은 이름과 달리 INSERT를 하나로 묶지 않는다. 그리고 IDENTITY 전략에서는 각 INSERT마다 DB가 만든 id를 받아야 해서 **JDBC 배치도 쓸 수 없다.** 습관 30개면 INSERT 30번이다. 지금 개수(최대 30)에서는 문제가 없다. 사진 수백 장을 한 번에 넣는 일이 생기면 SEQUENCE 전략과 배치 설정을 검토한다.

## 5. 흔한 함정

1. **`@Modifying` 없이 `@Query`로 DELETE를 쓰기.** Spring Data가 조회 쿼리로 알고 실행하려다 예외가 난다. 수정·삭제 쿼리에는 반드시 `@Modifying`을 붙인다.
2. **트랜잭션 밖에서 `@Modifying` 쿼리 부르기.** 수정 쿼리는 트랜잭션이 필요하다. 서비스 메서드에 `@Transactional`이 있는지 확인한다. 이 프로젝트의 서비스는 클래스에 `readOnly = true`가 기본이라, 쓰는 메서드마다 `@Transactional`로 덮어써야 한다.
3. **일괄 삭제 전에 같은 엔티티를 읽어 두기.** 앞에서 본 작업대·창고 불일치가 생긴다.
4. **부모를 먼저 지우기.** `pet`을 먼저 지우려 하면 `pet_trait.pet_id`가 가리킬 곳이 사라져 외래키 위반이 난다. 자식(습관)부터 지운다. 엔티티 삭제가 flush 때로 미뤄지는 덕분에 실수가 가려질 수도 있으니, 코드도 의도한 순서대로 쓴다.
5. **변경 감지를 믿고 트랜잭션을 빼먹기.** "값만 바꾸면 저장된다"는 트랜잭션 안에서만 사실이다.

## 6. 대안과 비교

| 방법 | 쿼리 수 | 작업대 일관성 | 엔티티 콜백·cascade |
| --- | --- | --- | --- |
| 이름 기반 `deleteByPetId` | 1 + N | 지켜진다 | 지켜진다 |
| **`@Modifying` JPQL (선택)** | 1 | 직접 조심해야 한다 | 무시된다 |
| `orphanRemoval` 컬렉션에서 `clear()` | N(+조회) | 지켜진다 | 지켜진다. 대신 양방향 연관관계 필요(01강) |
| `deleteAllInBatch(엔티티 목록)` | 1(+조회) | 직접 조심해야 한다 | 무시된다 |

습관에는 삭제 콜백이나 cascade가 없고, 삭제 전에 읽을 이유도 없다. 그래서 가장 단순하고 빠른 `@Modifying`을 골랐다.

## 직접 해 보기

1. `spring.jpa.show-sql=true`로 PATCH를 호출해 보자. UPDATE가 언제 찍히는가? 값을 바꾸지 않는 PATCH(`{}`)를 보내면 UPDATE가 나가는가?
2. `PetTraitRepository.deleteAllByPetId`의 `@Query`와 `@Modifying`을 지우고(이름 기반 삭제가 된다) 습관 3개를 PUT으로 교체해 보자. 찍히는 SQL 수를 비교하자.
3. `PetService.update`의 `@Transactional`을 지우고 PATCH를 호출해 보자. 응답에는 바뀐 이름이 보이는데, 다시 GET하면 어떤가? 이 메서드에는 지금 어떤 트랜잭션이 적용되고 있는지, 왜 저장되지 않는지 작업대 비유로 설명해 보자. `PetApiTest`를 돌리면 어떤 테스트가 이것을 잡는가?
