# 3단계 반려동물·앨범 강의

2단계에서는 "누가 로그인했는가"만 알면 됐다. 3단계부터는 **회원이 소유한 데이터**가 생긴다. 반려동물을 등록하고, 습관·성격을 적고, 사진을 올린다. 데이터에 주인이 생기면 새로운 질문이 따라온다. "이 데이터는 누구 것인가", "남이 id만 바꿔 넣으면 어떻게 되나", "주인이 떠나면 그 데이터는 어떻게 되나" 같은 것들이다.

3단계는 PR 두 개로 나눴다. 이 폴더도 같은 순서로 채운다.

- **1차 (01~08)**: 종, 반려동물, 습관·성격
- **1차 리뷰 반영 (09~11)**: PR #8 자동 리뷰가 찾은 문제를 고치며 배운 개념. 01·02·03·05·07·08강도 바뀐 코드에 맞춰 고쳤다.
- **2차 리뷰 반영 후속 분석 (12~14)**: 2차 리뷰에서 코드로 고치지 않은 항목(경쟁 상태, 배치 INSERT, 캐시, 프록시)을 H2와 PostgreSQL 17에서 재현해 분석한 강의.
- **3차 리뷰 반영 (15)**: 탈퇴와 다른 작업의 데드락·경쟁을 잠금 순서로 해결하고, 락 타임아웃과 409 응답을 더한 강의.
- **2차 (16~)**: 사진 업로드, 앨범, 타임라인 (예정)

각 강의는 2단계와 같은 순서로 썼다. **비유로 감을 잡고, 코드로 확인하고, 함정과 대안을 보고, 직접 해 본다.**

| 강의 | 주제 | 한 줄 비유 | 이 단계 코드에서 만나는 곳 |
| --- | --- | --- | --- |
| [01](01-entity-relationships.md) | 연관관계 매핑, LAZY, N+1, `@EntityGraph` | 서류에 적힌 "보호자 주민번호" 칸 | `Pet`, `PetTrait`, `PetRepository` |
| [02](02-ownership-and-idor.md) | 소유권 검사와 IDOR, 403 대신 404 | 호텔 객실 카드키 | `PetService.getOwnedPet` |
| [03](03-patch-partial-update.md) | PATCH 부분 수정, "안 보냄"과 "지움" | 수정 신청서의 빈칸 | `PetUpdateRequest`, `Pet.update` |
| [04](04-reference-data.md) | 기준 데이터 넣기, 멱등성 | 개점 전 진열대 채우기 | `SpeciesInitializer` |
| [05](05-domain-events.md) | 도메인 이벤트로 모듈 떼어 놓기 | 이사 갈 때 돌리는 전출 신고 | `MemberDeletedEvent`, `PetService.onMemberDeleted` |
| [06](06-clock-and-date-rules.md) | 날짜 검증, `Clock` 주입, 시간대 | 벽시계를 주입받는 직원 | `ClockConfig`, `Pet.validateDates` |
| [07](07-bulk-delete-and-dirty-checking.md) | 변경 감지와 일괄 삭제, 영속성 컨텍스트 | 작업대 위 서류와 창고 원본 | `PetService.update`, `PetTraitRepository` |
| [08](08-testing.md) | 엔티티 단위 테스트, 테스트 격리 | 교과서 예제와 실험실 청소 | `PetTest`, `PetApiTest` |
| [09](09-race-condition-and-pessimistic-lock.md) | 경쟁 조건, 비관적 락, 동시성 테스트 | 화이트보드를 지우고 다시 쓰는 두 사람 | `PetRepository.findByIdAndMemberIdForUpdate`, `PetTraitConcurrencyTest`, `PetUpdateConcurrencyTest` |
| [10](10-whitespace-and-validation-consistency.md) | 공백의 정의, 제어 문자 금지, 검증과 저장의 일관성, 엔티티 불변식 | 포장재를 다르게 아는 두 검수원 | `PetUpdateRequest`, `DomainPreconditions` |
| [11](11-transaction-boundary-and-dto.md) | 트랜잭션 안의 DTO 변환, 전파 속성 `MANDATORY` | 포장은 창고 안에서, 보호자 동반 필수 | `PetService`, `SpeciesService`, `PetController` |
| [12](12-check-then-act-and-db-constraints.md) | 확인 후 행동(Check-Then-Act) 경쟁, DB 제약, 예외 삼키기의 함정 | 예약 전화와 예약 장부 | `PetService.register`, `MemberService.signUp`, `SpeciesInitializer` |
| [13](13-identity-batch-insert-and-reference-data-cache.md) | `IDENTITY`와 JDBC 배치, 기준 데이터 캐시 | 편지를 한 통씩 vs 묶어서 | `PetTrait`, `SpeciesController` |
| [14](14-spring-proxy-and-self-invocation.md) | 스프링 프록시와 내부 호출(self-invocation) | 안내 데스크를 거치지 않는 직원끼리의 대화 | `PetService.delete/update`, `getOwnedPetForUpdate` |
| [15](15-deadlock-lock-ordering-and-lock-timeout.md) | 데드락과 잠금 순서, 락 타임아웃, 잠금 실패의 409 응답 | 좁은 골목의 일방통행 | `MemberService.getByIdForUpdate`, `PetService.onMemberDeleted`, `LockTimeouts`, `GlobalExceptionHandler` |

## 요청 흐름

```text
POST /api/pets   (Authorization: Bearer ...)
  → JwtAuthenticationFilter: 토큰에서 회원 id를 꺼내 SecurityContext에 (2단계 04강)
  → PetController.register (@AuthenticationPrincipal로 회원 id, @Valid로 형식 검사)
  → PetService.register  ─── 트랜잭션 시작 ───
       → MemberService.getByIdForUpdate: 회원 행 잠금 (탈퇴한 회원의 토큰이면 404, 탈퇴 중이면 끝날 때까지 대기) (12, 15)
       → SpeciesRepository.findByCode(Species.normalizeCode(" dog ") = "DOG") (04)
       → new Pet(...): 이름 정리·빈 이름 거부, 상태 결정, 날짜 검증 (03, 06, 10)
       → PetRepository.save
       → PetResponse로 변환 (종 이름 포함, 회원 정보는 뺌) (11)
     ─── 커밋 ───  컨트롤러는 DTO만 받는다

GET /api/pets/{petId}
  → PetService.getDetail → getOwnedPet: findWithSpeciesByIdAndMemberId (02)
       → 내 것이 아니거나 없으면 똑같이 404 PET_NOT_FOUND
       → species는 @EntityGraph로 같이 읽음 (01)
       → 트랜잭션 안에서 PetResponse로 변환 (11)

PATCH /api/pets/{petId}
  → getOwnedPetForUpdate: 반려동물 행 잠금 (삭제·습관 교체와 같은 열쇠, 09). 3초 넘게 못 얻으면 409 CONCURRENT_REQUEST (15)
  → pet.update(...): 이름·품종 정리와 길이 검사, 날짜 검증 → 커밋 때 변경 감지로 UPDATE (03, 07, 10)
  → PetResponse로 변환: 잠금 조회는 species를 조인하지 않으므로 종 이름을 단건 SELECT로 읽음 (11)

GET /api/species
  → SpeciesService.getAll: 트랜잭션 안에서 SpeciesResponse로 변환 (11)

GET /api/pets/{petId}/traits
  → verifyOwnership: existsByIdAndMemberId (엔티티를 읽지 않고 소유권만) (01, 02)

PUT /api/pets/{petId}/traits
  → getOwnedPetForUpdate: SELECT ... FOR UPDATE로 반려동물 행 잠금 (09)
       → 같은 반려동물에 대한 다른 교체·삭제는 커밋까지 대기
  → (잠그기 전에) 목록이 null이거나 30개를 넘으면 400 (10)
  → 기존 습관을 DELETE 한 번으로 → 새 목록 저장 (07)

DELETE /api/pets/{petId}
  → getOwnedPetForUpdate (잠금) → 습관 삭제 → 반려동물 삭제 (07, 09)

DELETE /api/members/me  (탈퇴)
  → MemberService.delete  ─── 트랜잭션 시작 ───
       → getByIdForUpdate: 회원 행 잠금. 같은 회원의 등록은 커밋까지 대기 (15)
       → MemberDeletedEvent 발행 → PetService.onMemberDeleted (MANDATORY: 이 트랜잭션 안에서만) (05, 11)
            → 반려동물 행을 id 순으로 먼저 잠금 (잠금 순서: 회원 → 반려동물 → 습관) (15)
            → 습관 → 반려동물 순으로 삭제
       → 회원 삭제
  → 하나라도 실패하면 전부 롤백
```

같은 흐름을 비유로 다시 보면 이렇다.

```text
반려동물 등록 = 동물병원 접수: 보호자 신분(토큰)을 확인하고, 접수표에 동물 종류(종 코드)를 적고,
              날짜가 말이 되는지(내일 태어난 강아지는 없다) 확인한 뒤 차트를 만든다.
조회         = 호텔 카드키: 내 방 번호가 아니면 "그런 방 없습니다". 남의 방이 있는지조차 알려 주지 않는다.
습관 교체     = 회의실 열쇠: 화이트보드를 지우고 다시 쓰려면 먼저 열쇠를 가져간다. 열쇠가 없으면 문 앞에서 기다린다.
탈퇴         = 전출 신고: 주민센터(회원)는 "이 사람 이사 갑니다"라고 알리기만 한다.
              병원, 도서관(각 모듈)이 알아서 자기 기록을 정리한다.
```

## 2단계와 이어지는 곳

- `@AuthenticationPrincipal Long memberId`: 2단계 04강의 "탑승권 주머니"에서 꺼낸 값이다. 회원 id는 **언제나 토큰에서** 꺼내고, 요청 본문이나 주소로 받지 않는다.
- `BusinessException(ErrorCode, message)`: 2단계 07강의 예외 구조에 "구체적인 이유" 메시지를 더했다. `INVALID_INPUT`이라도 어느 날짜가 왜 틀렸는지 알려 준다.
- 트랜잭션과 롤백: 2단계 05강의 "계좌 이체"를 이 단계에서 여러 번 다시 만난다(수정 실패, 탈퇴 연쇄 삭제).
