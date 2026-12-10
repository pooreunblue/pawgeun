# 05. 도메인 이벤트: 회원 모듈이 반려동물 모듈을 모르게 하기

> 이 강의 한 줄 요약: **"회원이 탈퇴했다"는 사실만 알리면, 그 회원의 데이터를 가진 각 모듈이 알아서 정리한다. 알리는 쪽은 누가 듣는지 모른다.**

## 1. 왜 필요한가

2단계의 탈퇴는 간단했다.

```java
memberRepository.delete(getById(id));
```

3단계부터는 반려동물이 회원을 외래키로 참조한다. 반려동물이 남아 있는 회원을 지우면 DB가 거부한다(외래키 위반). 그리고 설계 원칙에 **"사용자가 떠날 때 사진·아바타·대화를 모두 지울 수 있어야 한다"**가 있다. 회원을 지우기 전에 그 회원의 데이터를 전부 지워야 한다.

가장 먼저 떠오르는 방법은 이것이다.

```java
// MemberService.delete
petService.deleteAllOf(memberId);
albumService.deleteAllOf(memberId);     // 2차
avatarService.deleteAllOf(memberId);    // 4단계
messageService.deleteAllOf(memberId);   // 6단계
chatService.deleteAllOf(memberId);      // 7단계
...
memberRepository.delete(member);
```

동작은 한다. 하지만 **회원 모듈이 모든 모듈을 알아야 한다.** 새 기능이 생길 때마다 `MemberService`를 고쳐야 하고, 깜빡하면 탈퇴한 회원의 사진이 영원히 남는다. 의존 방향도 거꾸로다. 반려동물은 회원에 의존하는 것이 자연스럽다(반려동물에는 주인이 있다). 그런데 회원이 반려동물을 부르면 서로가 서로를 아는 관계가 된다.

### 비유: 이사 갈 때의 전출 신고

이사를 가면 주민센터에 **전출 신고**만 한다. 주민센터가 병원, 도서관, 헬스장에 일일이 전화하지 않는다. 각 기관이 "전출 소식"을 받아 보고 알아서 자기 기록을 정리한다. 새로 생긴 기관도 소식을 구독하기만 하면 되고, 주민센터의 업무 절차는 바뀌지 않는다.

- 주민센터 = `MemberService` (이벤트를 **발행**한다)
- 전출 소식 = `MemberDeletedEvent`
- 병원, 도서관 = `PetService`, 2차의 사진 서비스... (이벤트를 **구독**한다)

## 2. 동작 원리

스프링에는 애플리케이션 안에서 쓰는 이벤트 장치가 있다.

```text
publisher.publishEvent(이벤트 객체)
   → 스프링이 그 타입을 받는 @EventListener 메서드를 모두 찾아 호출
```

중요한 성질이 두 가지 있다.

1. **기본은 동기(synchronous)다.** `publishEvent`는 모든 리스너가 끝날 때까지 기다렸다가 돌아온다. 별도 스레드가 아니다.
2. **같은 트랜잭션 안에서 실행된다.** 리스너는 발행한 쪽과 같은 스레드에서 돌기 때문에, 발행한 쪽의 트랜잭션에 그대로 참여한다.

그래서 이렇게 된다.

```text
MemberService.delete  ─── 트랜잭션 시작 ───────────────────────────┐
  │ getById(42)                                                     │
  │ publishEvent(MemberDeletedEvent(42))                            │
  │    └→ PetService.onMemberDeleted                                │
  │         DELETE FROM pet_trait WHERE pet_id IN (...)             │
  │         DELETE FROM pet WHERE member_id = 42                    │
  │ memberRepository.delete(member)                                 │
  └─── 커밋: DELETE FROM member WHERE id = 42 ──────────────────────┘
       리스너든 본문이든 어디서 예외가 나면 → 전부 롤백
```

**전부 지워지거나, 하나도 안 지워진다.** 반려동물은 지워졌는데 회원은 남아 있는 "반쯤 탈퇴한" 상태가 생기지 않는다.

## 3. 이 프로젝트의 코드 읽기

### 이벤트

```java
// member/event/MemberDeletedEvent.java
public record MemberDeletedEvent(Long memberId) {
}
```

이벤트는 **이미 일어난 사실**이다. 그래서 이름이 과거형(`Deleted`)이다. "지워라"(`DeleteMemberCommand`)가 아니라 "지워졌다(지워지는 중이다)"를 알린다. 담는 정보는 최소한으로 한다. 엔티티(`Member`)를 통째로 넣지 않고 id만 넣었다. 리스너가 엔티티를 건드려 예상치 못한 변경을 만들 여지를 없애기 위해서다.

위치가 `member` 패키지인 점도 중요하다. 이벤트는 **발행하는 쪽의 것**이다. 반려동물 모듈은 회원 모듈의 이벤트를 import하고(자연스러운 방향), 회원 모듈은 반려동물 모듈을 import하지 않는다.

### 발행

```java
// MemberService.java
@Transactional
public void delete(Long id) {
    Member member = memberRepository.findByIdForUpdate(id)    // 회원 행을 잠그고 읽는다(15강)
            .orElseThrow(() -> new BusinessException(ErrorCode.MEMBER_NOT_FOUND));
    eventPublisher.publishEvent(new MemberDeletedEvent(id));   // 먼저 알리고
    memberRepository.delete(member);                           // 그다음 지운다
}
```

`findByIdForUpdate`는 회원 행을 잠근다(`SELECT ... FOR UPDATE`). 같은 회원의 반려동물 등록이 탈퇴와 겹치지 않게 줄 세우기 위해서다. 처음에는 잠그지 않는 `getById`였다. 왜 바꿨는지는 12강(문제)과 15강(해법)에 있다.

"전출 신고를 받은 기관들이 정리를 끝낸 뒤, 주민등록을 말소한다." 리스너가 자식 데이터를 먼저 지워야 회원을 지울 때 외래키 위반이 없다.

사실 지금 코드에서는 두 줄의 순서를 바꿔도 테스트가 통과한다(직접 바꿔 보고 확인했다). `memberRepository.delete`는 SQL을 바로 보내지 않고 **커밋 직전 flush 때** 보낸다. 반면 리스너의 일괄 삭제(`@Modifying` 쿼리)는 **즉시** 실행된다(07강). 그래서 코드 순서와 상관없이 DB에는 "습관 → 반려동물 → 회원" 순서로 DELETE가 도착한다.

그래도 발행을 먼저 쓰는 이유는, 그 통과가 **flush 시점이라는 우연**에 기대고 있기 때문이다. 누군가 중간에 `flush()`를 넣거나, 리스너의 쿼리가 회원 테이블을 건드려 Hibernate가 자동 flush를 하게 되면, 회원 DELETE가 먼저 나가 외래키 위반이 난다. 코드 순서를 "의도한 실행 순서"와 같게 써 두면 그런 변화에도 안전하고, 읽는 사람도 헷갈리지 않는다.

`ApplicationEventPublisher`는 스프링이 기본으로 제공하는 빈이라 생성자로 주입받기만 하면 된다.

### 구독

```java
// PetService.java
@EventListener
@Transactional(propagation = Propagation.MANDATORY)
public void onMemberDeleted(MemberDeletedEvent event) {
    petRepository.lockIdsByMemberId(event.memberId());          // 반려동물 행을 먼저 잠근다(15강)
    petTraitRepository.deleteAllByMemberId(event.memberId());   // 손자(습관)부터 지우고
    petRepository.deleteAllByMemberId(event.memberId());        // 그다음 자식(반려동물)
}
```

- **`@EventListener`**: 이 메서드가 `MemberDeletedEvent`를 받는다는 표시다. 타입으로 연결되므로 발행하는 쪽은 이 메서드의 존재를 모른다.
- **`@Transactional(propagation = Propagation.MANDATORY)`**: 이미 진행 중인 트랜잭션에 참여한다. `PetService`가 클래스 전체에 `readOnly = true`를 걸어 두었기 때문에, 쓰기 메서드인 여기서 덮어썼다.
  - 1차 구현은 기본 전파 `REQUIRED`였다. `REQUIRED`는 "있으면 참여, 없으면 새로 시작"이다. 그래서 누군가 이 메서드를 트랜잭션 없이 부르면 **혼자 새 트랜잭션을 열어 조용히 커밋한다.** 탈퇴와 롤백을 공유한다는 이 리스너의 전제가 깨졌는데도 아무도 모른다.
  - `MANDATORY`는 "반드시 이미 있어야 하고, 없으면 `IllegalTransactionStateException`"이다. 전제를 주석이 아니라 코드가 지키게 된다. PR 리뷰를 반영해 바꿨고, 전파 속성 전반은 11강에서 다룬다.
- **잠금 순서**: 지우기 전에 반려동물 행부터 잠근다. 반려동물 삭제·습관 교체가 "반려동물 잠금 → 습관"의 순서로 일하므로, 습관부터 손대면 서로 반대 순서로 기다리는 데드락이 난다. 지우는 순서와 잠그는 순서가 다를 수 있다는 점이 핵심이다(15강).
- **삭제 순서**: 습관 → 반려동물. 외래키가 가리키는 쪽(부모)을 나중에 지운다. 2차에서 사진 리스너가 생기면 "사진 → 반려동물" 순서도 맞춰야 한다. 리스너가 여러 개일 때는 `@Order`로 순서를 정할 수 있다.

### 테스트

```java
// PetApiTest.java
@Test
void 탈퇴하면_내_반려동물과_기록이_모두_지워지고_남의_것은_남는다() {
    ...
    call(delete("/api/members/me"), leaving, null).andExpect(status().isNoContent());

    assertThat(memberRepository.count()).isEqualTo(1);    // 남은 회원 한 명
    assertThat(petRepository.count()).isEqualTo(1);       // 남의 반려동물은 남는다
    assertThat(petTraitRepository.count()).isZero();
}
```

"내 것만 지워지고 남의 것은 남는다"를 함께 확인한다. 조건 없이 전부 지우는 버그도 이 테스트가 잡는다.

## 4. 흔한 함정

1. **`@TransactionalEventListener`와 헷갈리기.** 이것은 기본적으로 **커밋이 끝난 뒤**(`AFTER_COMMIT`) 실행된다. 우리 경우라면 회원 DELETE가 반려동물보다 먼저 커밋되려다 외래키 위반이 난다. 설령 성공하더라도 정리 작업이 롤백 범위 밖에 놓인다.
   실제로 `@EventListener`를 `@TransactionalEventListener`로 바꿔 보면, 그 전에 **서버가 아예 뜨지 않는다.**
   ```text
   IllegalStateException: @TransactionalEventListener method must not be annotated with
   @Transactional unless when declared as REQUIRES_NEW or NOT_SUPPORTED
   ```
   커밋이 끝난 뒤에는 원래 트랜잭션에 참여할 수 없으므로, Spring이 이 조합을 기동 단계에서 막는다. 메서드의 `@Transactional`을 지워도 마찬가지다. 클래스에 붙은 `@Transactional(readOnly = true)`가 이 메서드에도 적용되기 때문이다(직접 확인했다).
   "같이 성공하고 같이 실패해야 하는 정리"는 `@EventListener`, "커밋이 확정된 뒤에 해도 되는 부수 작업"(알림 발송, 외부 파일 삭제)은 `@TransactionalEventListener`다. 후자를 쓸 때는 리스너를 `@Transactional`이 없는 별도 클래스에 두거나 `REQUIRES_NEW`로 새 트랜잭션을 연다.
2. **`@Async`를 붙이기.** 비동기로 바꾸면 다른 스레드에서 실행되어 트랜잭션이 분리된다. 탈퇴는 성공했는데 정리는 실패하는 상황이 생긴다.
3. **리스너에서 예외를 삼키기.** `try-catch`로 예외를 먹으면 "정리 실패 + 탈퇴 성공"이 된다. 데이터가 남는 것을 막으려면 예외가 그대로 올라가 전체를 롤백시켜야 한다.
4. **이벤트가 흐름을 숨긴다.** `MemberService`만 읽어서는 탈퇴 때 무엇이 지워지는지 보이지 않는다. 그래서 이벤트 클래스에 "회원을 참조하는 모듈은 이 이벤트를 듣고 지운다"는 설명을 적어 두었다. IDE의 "사용처 찾기"로 `MemberDeletedEvent`를 검색하면 리스너가 모두 나온다.

## 5. 대안과 비교

| 방법 | 회원 모듈이 아는 것 | 같은 트랜잭션 | 파일 같은 DB 밖 자원 | 비고 |
| --- | --- | --- | --- | --- |
| 직접 호출 | 모든 모듈 | 예 | 처리 가능 | 모듈이 늘수록 `MemberService`가 커진다 |
| DB `ON DELETE CASCADE` | 없음 | 예(DB가 처리) | **처리 못 함** | 2차의 사진 파일은 DB 밖에 있다 |
| JPA `cascade = REMOVE` | 양방향 컬렉션 필요 | 예 | 처리 못 함 | 01강의 양방향 단점이 따라온다. 행마다 DELETE가 나간다 |
| **`@EventListener` (선택)** | 이벤트 하나 | 예 | 처리 가능 | 흐름이 코드에 직접 드러나지 않는다 |
| 메시지 큐(Kafka 등) | 이벤트 하나 | 아니오 | 처리 가능 | 서버가 여러 개로 나뉠 때. 지금은 과하다 |

DB 캐스케이드는 가장 간단하고 빠르다. 하지만 2차에서 사진 **파일**을 지워야 한다. DB 행은 캐스케이드로 사라져도 디스크의 파일은 남는다. 이 앱에서 "떠날 때 사진을 모두 지운다"는 약속을 지키려면, 애플리케이션이 삭제 흐름을 쥐고 있어야 한다.

### 파일 삭제는 언제 하나 (2차 미리 보기)

파일 삭제는 롤백할 수 없다. 트랜잭션 중간에 파일을 지웠는데 나중에 DB가 롤백되면, DB에는 사진 행이 있는데 파일은 없는 상태가 된다. 그래서 2차에서는 "DB 행 삭제는 `@EventListener`(같은 트랜잭션), 파일 삭제는 커밋 후"로 나누는 것을 검토한다. 의사결정 기록의 "추후 재검토"에 적어 둔 내용이다.

## 직접 해 보기

1. `MemberService.delete`에서 `publishEvent` 줄을 `memberRepository.delete` **뒤로** 옮기고, `spring.jpa.show-sql=true`로 탈퇴 테스트를 돌려 보자. 테스트는 통과한다. DELETE SQL이 어떤 순서로 찍히는지 보고, 코드 순서와 실행 순서가 왜 다른지 설명해 보자. (힌트: 07강)
2. 1번 상태에서 `memberRepository.delete(member);` 바로 다음 줄에 `memberRepository.flush();`를 넣어 보자. 이번에는 어떻게 되는가? 확인했으면 모두 되돌리자.
3. `PetService.onMemberDeleted` 끝에 `throw new IllegalStateException("테스트")`를 넣고 탈퇴를 호출해 보자. 회원이 지워졌는가? 되돌리자.
4. `@EventListener`를 `@TransactionalEventListener`로 바꾸고 테스트를 돌려 보자. 어떤 메시지와 함께 무엇이 실패하는가?
5. `PetApiTest.탈퇴_리스너는_트랜잭션_밖에서_부르면_실패한다`를 읽고, `onMemberDeleted`의 전파를 `MANDATORY`에서 기본값으로 바꿔 돌려 보자. 테스트가 어떻게 실패하는가? 그 실패가 의미하는 "조용히 일어난 일"은 무엇인가? 되돌리자.
