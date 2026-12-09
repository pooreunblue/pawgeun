# 01. 연관관계 매핑: @ManyToOne, LAZY, N+1, @EntityGraph

> 이 강의 한 줄 요약: **테이블은 "남의 id"를 칸에 적어 관계를 맺고, JPA는 그 칸을 "객체 참조"로 보여 준다. 다만 참조를 따라갈 때마다 SQL이 나갈 수 있으니, 언제 읽을지를 정해 줘야 한다.**

## 1. 왜 필요한가

반려동물에는 주인(회원)과 종이 있다. DB에서는 이렇게 표현한다.

```text
pet 테이블
| id | member_id | species_id | name | ... |
|  1 |        42 |          1 | 뭉치 | ... |
```

`member_id` 칸에 회원의 id를 적어 둔다. 이것이 **외래키(FK)**다. 자바에서는 숫자 대신 객체로 다루고 싶다. `pet.getMember().getNickname()`처럼 말이다. 이 둘을 이어 주는 것이 연관관계 매핑이다.

### 비유: 서류의 "보호자 주민번호" 칸

동물병원 차트에는 보호자 이름이 아니라 **보호자 주민번호**가 적혀 있다(외래키). 보호자 정보가 필요하면 그 번호로 주민 명부를 찾아본다(조인 또는 추가 조회). 차트에 보호자 정보를 통째로 복사해 두지 않는 이유는, 보호자가 전화번호를 바꾸면 차트를 전부 고쳐야 하기 때문이다.

JPA의 `@ManyToOne`은 "이 칸의 번호로 명부를 찾아 객체로 보여 줘"라는 표시다.

## 2. 동작 원리

### @ManyToOne과 @JoinColumn

```java
// Pet.java
@ManyToOne(fetch = FetchType.LAZY, optional = false)   // 반려동물 여럿(Many)이 회원 하나(One)에 속한다
@JoinColumn(name = "member_id", nullable = false)      // 그 관계를 member_id 칸으로 표현한다
private Member member;
```

- **Many-to-One**: 이쪽(Pet)이 "여럿", 저쪽(Member)이 "하나"다. 외래키 칸은 항상 "여럿" 쪽 테이블에 있다. 회원 테이블에 반려동물 id를 적는 칸을 둘 수는 없다(몇 마리일지 모르니까).
- **`optional = false` + `nullable = false`**: 주인 없는 반려동물은 없다. 앞의 것은 JPA에게, 뒤의 것은 DB 스키마(`NOT NULL`)에게 하는 말이다.

### 단방향과 양방향

이 프로젝트는 `Pet → Member`, `PetTrait → Pet` 방향으로만 참조한다(**단방향**). 반대로 `Member`에 `List<Pet> pets`를, `Pet`에 `List<PetTrait> traits`를 두면 **양방향**이 된다.

| | 단방향 (선택) | 양방향 |
| --- | --- | --- |
| 코드 | `PetTrait`만 `pet`을 안다 | `Pet`도 `traits` 목록을 가진다 |
| 장점 | 단순하다. 연관관계의 주인을 고민할 필요가 없다 | `pet.getTraits()`로 바로 꺼낼 수 있다 |
| 단점 | 목록은 Repository로 따로 조회해야 한다 | 양쪽 값을 함께 맞춰야 한다(한쪽만 고치면 메모리와 DB가 어긋난다). 회원 모듈이 반려동물 모듈을 알게 된다 |

비유: 차트에 보호자 번호를 적는 것(단방향)은 자연스럽다. 그런데 주민 명부에 "이 사람이 다니는 병원의 차트 번호 목록"까지 적어 두면(양방향), 차트가 생기고 없어질 때마다 명부도 같이 고쳐야 한다. 특히 `Member`는 회원 모듈의 것이라, 거기에 `pets`를 두면 회원 모듈이 반려동물 모듈에 의존하게 된다. 이 의존을 끊는 방법은 05강에서 본다.

### LAZY와 EAGER: 언제 읽을까

`@ManyToOne`의 기본값은 **EAGER**(즉시 로딩)다. 반려동물을 읽을 때 회원도 무조건 같이 읽는다. 우리는 **LAZY**(지연 로딩)로 바꿨다.

```text
LAZY:  pet을 읽음 → member 자리에는 "대리인(프록시)"만 둠
       → pet.getMember().getNickname()을 부르는 순간 그때 SELECT member ...
EAGER: pet을 읽을 때 member도 항상 함께 읽음 (안 쓰더라도)
```

비유: LAZY는 **"필요하면 그때 명부를 찾으러 가는 직원"**이다. 차트만 보면 되는 일에 명부까지 들고 오지 않는다. EAGER는 차트를 꺼낼 때마다 명부도 무조건 함께 들고 오는 직원이다. 일이 단순할 때는 편하지만, 차트 100장을 꺼내면 명부도 100번 찾으러 간다.

실무 원칙은 **"연관관계는 전부 LAZY로 두고, 필요한 곳에서만 같이 읽어 오라고 명시한다"**이다.

## 3. N+1 문제

### 무엇이 문제인가

내 반려동물 목록을 응답할 때 `PetResponse`에 종 이름이 들어간다.

```java
// PetResponse.from
pet.getSpecies().getName()
```

`species`가 LAZY라면 이렇게 된다.

```text
SELECT * FROM pet WHERE member_id = 42           ← 1번 (반려동물 N마리)
SELECT * FROM species WHERE id = 1               ← 반려동물마다 1번씩
SELECT * FROM species WHERE id = 1                  (같은 id면 1차 캐시 덕에 줄기도 한다)
...
```

목록 쿼리 **1번**에 종 조회 **N번**이 붙는다. 그래서 "N+1"이다. 반려동물이 3마리면 티가 안 나지만, 2차의 사진 목록(수십~수백 장)에서 같은 실수를 하면 한 번의 요청이 수백 개의 쿼리가 된다.

비유: 학생 30명 명단을 받아서, 담임 선생님 이름을 알려고 교무실에 **30번** 다녀오는 것이다. 처음에 "담임 이름도 같이 적어 주세요"라고 한 번에 부탁했어야 한다.

### 또 하나의 문제: open-in-view=false

이 프로젝트는 `spring.jpa.open-in-view=false`다(2단계 05강). 트랜잭션은 서비스 메서드가 끝나면 닫힌다. 1차 구현에서는 `PetResponse.from(pet)`을 **컨트롤러**에서, 즉 트랜잭션이 끝난 뒤에 불렀다(리뷰 반영 후에는 서비스 안으로 옮겼다. 11강). 그때 LAZY 프록시를 건드리면 DB에 갈 수 없어서 `LazyInitializationException`이 난다.

즉 1차 구현에서는 "필요한 연관 객체는 서비스 안에서 미리 읽어 둔다"가 성능 문제를 넘어 **동작의 조건**이었다. 리뷰 반영 후에는 DTO 변환이 트랜잭션 안에서 일어나므로 빠뜨려도 동작은 한다. 다만 아래의 N+1이 조용히 생긴다. 그래서 지금은 다시 **성능의 조건**이다(11강).

### 해법: @EntityGraph

```java
// PetRepository.java
@EntityGraph(attributePaths = "species")          // species를 조인으로 함께 읽어라
List<Pet> findAllByMemberIdOrderByIdAsc(Long memberId);

@EntityGraph(attributePaths = "species")
Optional<Pet> findWithSpeciesByIdAndMemberId(Long id, Long memberId);
```

메서드 이름의 `With` 부분이 눈에 띈다. Spring Data는 `find`와 `By` 사이의 글자를 무시한다. 그래서 `findWithSpeciesByIdAndMemberId`는 `findByIdAndMemberId`와 같은 조건(`id = ? and member_id = ?`)으로 해석된다. 이름에 "species도 같이 읽는다"는 사실을 드러내려고 붙였다.

`@EntityGraph`는 "이 조회에서는 species를 LAZY가 아니라 같이 읽어 와"라는 **조회별 주문**이다. Hibernate는 이것을 조인 쿼리 하나로 바꾼다. 실제로 찍힌 SQL은 이렇다(열 목록은 줄였다).

```sql
select p1_0.id, ..., s1_0.id, s1_0.code, s1_0.name, ...
from pet p1_0 join species s1_0 on s1_0.id = p1_0.species_id
where p1_0.member_id = ?
```

`left join`이 아니라 `join`(내부 조인)인 이유는 `optional = false` 때문이다. "종이 없는 반려동물은 없다"고 알려 줬으니, Hibernate가 더 빠른 내부 조인을 고른다.

`@EntityGraph`를 빼면 실제로 이렇게 된다(테스트로 확인했다).

```text
[1차 구현: 컨트롤러에서 변환]
select ... from pet p1_0 where p1_0.member_id=?     ← 반려동물 목록
(트랜잭션이 끝난 뒤 PetResponse.from 호출)
→ LazyInitializationException: Could not initialize proxy [Species#1] - no session

[리뷰 반영 후: 서비스(트랜잭션 안)에서 변환]
select ... from pet p1_0 where p1_0.member_id=?     ← 반려동물 목록
select ... from species s1_0 where s1_0.id=?        ← 종마다 추가 조회 (N+1)
→ 응답은 정상
```

엔티티의 기본값은 LAZY로 두고, **필요한 조회에만** 함께 읽기를 붙인다. 목록 화면에서는 종이 필요하니 붙이고, 반려동물 삭제처럼 종이 필요 없는 곳에서는 붙이지 않는다.

`member`에는 붙이지 않았다. 응답에 회원 정보가 없기 때문이다. `findWithSpeciesByIdAndMemberId`의 `MemberId` 조건은 `pet.member_id` 칸만 보면 되므로 회원 테이블과 조인하지 않는다.

### 용도별로 조회를 나누기 (리뷰 반영)

1차 구현에서는 반려동물 하나를 꺼내는 조회가 `@EntityGraph`가 붙은 메서드 하나뿐이었다. 그래서 종이 필요 없는 삭제, 습관 조회·교체에서도 매번 `species`와 조인했다. PR 리뷰에서 이 점을 지적받아 용도별로 나눴다.

| 조회 | 읽는 것 | 쓰는 곳 |
| --- | --- | --- |
| `findWithSpeciesByIdAndMemberId` | 반려동물 + 종 (조인) | 상세 조회 (응답에 종 이름이 들어가고, 잠그지 않는 조회) |
| `findByIdAndMemberIdForUpdate` | 반려동물만, 행 잠금 | 습관 교체, 반려동물 삭제, 반려동물 수정 (09강). 수정은 응답에 종 이름이 필요하지만 조인하지 않고 따로 읽는다. 이유는 09강에 있다(PostgreSQL + Hibernate에서는 조인해도 종 행이 잠기지 않는 것을 확인했으나, 이식성과 단순함을 위해 조인하지 않았다) |
| `existsByIdAndMemberId` | 아무것도 안 읽음, 있는지만 | 습관 조회 |

`exists...`는 엔티티를 만들지 않고 이런 쿼리 하나로 끝난다.

```sql
select p1_0.id from pet p1_0 where p1_0.id = ? and p1_0.member_id = ? fetch first ? rows only
```

"무엇이 필요한가"를 조회마다 정확히 주문한다는 같은 원칙을 한 단계 더 밀고 간 것이다. 다만 종 테이블은 행이 하나뿐이라 이 정리로 빨라지는 정도는 아주 작다. 진짜 이유는 다음 두 가지다. 잠금 조회(09강)를 새로 만들어야 했고, 메서드 이름만 보고도 무엇을 읽는지 알 수 있게 하고 싶었다.

## 4. 이 프로젝트의 코드 읽기

```java
// PetTrait.java: 습관 한 줄은 반려동물 하나에 속한다
@ManyToOne(fetch = FetchType.LAZY, optional = false)
@JoinColumn(name = "pet_id", nullable = false)
private Pet pet;

// Pet.java의 테이블 선언: 외래키 칸에 인덱스
@Table(name = "pet", indexes = @Index(name = "idx_pet_member", columnList = "member_id"))
```

`member_id`에 인덱스를 둔 이유: "내 반려동물 목록"은 언제나 `WHERE member_id = ?`로 찾는다. 인덱스가 없으면 반려동물 전체를 처음부터 끝까지 훑는다. **PostgreSQL은 외래키 칸에 인덱스를 자동으로 만들지 않는다.** 그래서 직접 선언했다(`pet_trait.pet_id`도 같은 이유).

비유: 책 뒤의 "찾아보기(색인)"다. 색인이 없으면 "뭉치"가 나오는 쪽을 찾으려고 책 전체를 넘겨야 한다.

## 5. 흔한 함정

1. **EAGER를 기본값 그대로 두기.** `@ManyToOne`의 기본은 EAGER라, 아무것도 안 적으면 즉시 로딩이 된다. 반드시 `fetch = LAZY`를 적는다.
2. **엔티티를 그대로 JSON으로 내보내기.** Jackson이 `pet.getMember()`를 따라가 회원의 `passwordHash`까지 직렬화하거나, 프록시를 만나 예외가 난다. 그래서 `PetResponse`라는 DTO로 필요한 값만 옮긴다(2단계 06강).
3. **N+1을 테스트가 못 잡는다.** 결과는 맞게 나오고 쿼리만 많아지기 때문이다. `spring.jpa.show-sql=true`로 쿼리 수를 눈으로 확인하는 습관이 필요하다.
4. **양방향을 "편해서" 추가하기.** 한쪽만 고치는 실수, 순환 참조로 인한 JSON 무한 루프, 모듈 간 의존이 따라온다. 필요가 분명할 때만 둔다.

## 6. 대안과 비교

| 방법 | 쿼리 | 언제 |
| --- | --- | --- |
| `@EntityGraph` (선택) | 조인 1번 | 메서드 이름 쿼리에 "같이 읽기"만 더하고 싶을 때 |
| JPQL `join fetch` | 조인 1번 | 조건이 복잡해서 `@Query`를 직접 쓸 때 |
| `default_batch_fetch_size` | 1 + (N/배치크기)번 | 컬렉션을 여러 개 함께 읽어야 할 때(조인하면 행이 폭발할 때) |
| DTO 직접 조회(`select new ...`) | 1번 | 엔티티가 필요 없고 화면용 값만 필요할 때 |

## 직접 해 보기

1. `application.properties`에 `spring.jpa.show-sql=true`를 켜고 `GET /api/pets`를 호출해 보자. 조인이 들어간 SELECT가 한 번만 나가는지 확인하자.
2. `PetRepository.findAllByMemberIdOrderByIdAsc`의 `@EntityGraph`를 지우고 `spring.jpa.show-sql=true`로 `PetApiTest.내_목록에는_내_반려동물만_나온다`를 돌려 보자. 테스트는 **통과**하지만 `select ... from species s1_0 where s1_0.id=?`가 따로 찍힌다. 리뷰 반영 전(엔티티를 컨트롤러에서 DTO로 바꾸던 때)에는 같은 실험이 `LazyInitializationException`으로 실패했다. 왜 결과가 달라졌는지 11강에서 확인하자.
3. 2번의 차이를 표로 정리해 보자. "트랜잭션 밖에서 변환"과 "트랜잭션 안에서 변환" 각각에서 `@EntityGraph`를 빠뜨리면 무엇이 일어나는가? 어느 쪽이 더 빨리 발견되는가?
4. 생각해 보기: `Pet`에 `@OneToMany List<PetTrait> traits`를 두고 `PetResponse`에 습관까지 넣는다면, 반려동물 10마리 목록을 조회할 때 쿼리가 몇 번 나갈까?
