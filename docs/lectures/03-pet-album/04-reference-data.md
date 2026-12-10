# 04. 기준 데이터 넣기와 멱등성

> 이 강의 한 줄 요약: **사용자가 만들지 않지만 서버에 처음부터 있어야 하는 데이터(종 목록)가 있다. 이것을 넣는 코드는 "몇 번을 실행해도 결과가 같게" 만들어야 한다.**

## 1. 왜 필요한가

반려동물을 등록하려면 종(강아지, 고양이...)을 골라야 한다. 그런데 종은 사용자가 만드는 데이터가 아니다. 서비스가 "우리는 강아지 월드부터 연다"고 정한 것이다. 서버가 처음 뜰 때 DB에 이미 있어야 한다.

이런 데이터를 **기준 데이터(reference data)** 또는 **마스터 데이터**라고 한다. 국가 코드, 은행 목록, 상품 분류 같은 것들이다.

### 비유: 개점 전 진열대 채우기

편의점이 문을 열기 전에 직원이 진열대를 채운다. 그런데 매일 아침 출근할 때마다 "라면 10개를 진열대에 올린다"를 그대로 하면, 어제 남은 라면 위에 또 10개가 쌓인다. 올바른 지시는 **"라면 칸이 비어 있으면 채운다"**이다. 그러면 몇 번 출근해도 진열대는 같은 상태가 된다.

이것을 **멱등성(idempotency)**이라고 한다. 같은 일을 한 번 하든 열 번 하든 결과가 같은 성질이다.

## 2. 동작 원리: 여러 가지 방법

### 방법 1. data.sql

Spring Boot는 `src/main/resources/data.sql`이 있으면 기동할 때 실행한다.

```sql
INSERT INTO species (code, name, created_at, updated_at) VALUES ('DOG', '강아지', now(), now());
```

문제는 **서버를 켤 때마다 실행된다는 것**이다. 두 번째 기동에서 `code` 유니크 제약에 걸려 서버가 뜨지 않는다. 중복을 피하려면 "없을 때만 넣기" SQL이 필요한데, 이 문법이 DB마다 다르다.

```sql
-- PostgreSQL
INSERT INTO species (...) VALUES (...) ON CONFLICT (code) DO NOTHING;
-- H2, 표준 SQL
MERGE INTO species ...
```

이 프로젝트는 운영에 PostgreSQL, 테스트에 H2를 쓴다(2단계 08강). 한 SQL 파일로 둘 다 맞추기가 까다롭다. 또 `ddl-auto`로 테이블이 만들어지기 **전에** SQL이 실행되지 않게 순서 설정(`spring.jpa.defer-datasource-initialization`)도 챙겨야 한다.

### 방법 2. Flyway 마이그레이션

```text
V1__create_tables.sql
V2__insert_species.sql    ← 한 번만 실행되고, 실행 기록이 DB에 남는다
```

Flyway는 **어떤 스크립트를 이미 실행했는지 DB에 기록**한다. 그래서 각 스크립트는 딱 한 번만 실행된다. 기준 데이터를 넣는 정석이다. 하지만 Flyway를 도입하면 테이블 생성도 Flyway로 해야 하므로, 지금의 `ddl-auto=update`를 전부 바꾸는 별도 작업이 된다. 2단계 의사결정 기록에 "데이터가 쌓이기 전에 Flyway로 교체"가 이미 예정되어 있으니 그때 함께 옮긴다.

### 방법 3. 애플리케이션 코드 (선택)

서버가 뜬 직후 자바 코드가 "없으면 넣기"를 한다. DB 종류와 상관없이 JPA로 동작한다.

### 방법 4. 테이블 없이 enum만

```java
enum Species { DOG, CAT }
```

가장 단순하다. 하지만 ERD에서 월드(WORLD)가 종을 외래키로 참조하고, 종에 이름·월드 배경 같은 속성이 붙는다. 또 설계 원칙이 "종 추가는 데이터 한 줄로"다. 그래서 테이블로 두었다. 반면 습관 분류(`TraitCategory`)는 코드가 분류마다 다르게 동작할(7단계 프롬프트 조립) 값이라 enum으로 두었다. **"코드가 값마다 다르게 행동하는가"**가 enum과 테이블을 가르는 좋은 기준이다.

## 3. 이 프로젝트의 코드 읽기

```java
// SpeciesInitializer.java
@Component
@RequiredArgsConstructor
public class SpeciesInitializer implements ApplicationRunner {

    static final List<Default> DEFAULTS = List.of(
            new Default("DOG", "강아지"));

    record Default(String code, String name) {
    }

    private final SpeciesRepository speciesRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        for (Default species : DEFAULTS) {
            if (!speciesRepository.existsByCode(species.code())) {      // 비어 있으면
                speciesRepository.save(new Species(species.code(), species.name()));  // 채운다
                log.info("종 추가: {}", species.code());
            }
        }
    }
}
```

- **`ApplicationRunner`**: 스프링이 빈을 모두 만들고 서버가 준비된 직후 `run`을 한 번 호출한다. 이 시점에는 `ddl-auto`가 테이블을 이미 만들어 두었다.
- **`existsByCode`로 확인 후 저장**: 진열대가 비어 있을 때만 채운다. 서버를 백 번 재시작해도 강아지는 한 줄이다.
- **`Default` record를 따로 둔 이유**: `List<Species>`에 엔티티를 직접 담아 두면 static 필드에 엔티티 객체가 계속 살아 있게 된다. 엔티티는 영속성 컨텍스트가 관리하는 "살아 있는 객체"라서, 전역으로 공유하면 저장 후 id가 채워지는 등 예상하기 어려운 상태 변화가 생긴다. 값만 담은 record로 두고, 저장할 때마다 새 엔티티를 만든다.

### 종을 id가 아니라 코드로 받는 이유

```java
// PetCreateRequest.java
@NotBlank
String speciesCode,     // "DOG"
```

DB id는 **환경마다 다를 수 있다.** 로컬에서는 강아지가 1번이지만, 운영에서 고양이를 먼저 넣었다면 강아지는 2번일 수 있다. 앱에 `speciesId: 1`을 하드코딩하면 환경에 따라 다른 종이 등록된다. `"DOG"`는 어디서나 같다.

비유: 국제 우편에 나라를 적을 때 "목록의 37번째 나라"가 아니라 `KR`이라고 적는 것과 같다.

## 4. 흔한 함정

1. **"없으면 넣기"를 빼먹기.** 무조건 INSERT하면 두 번째 기동부터 실패하거나 중복 행이 쌓인다.
2. **여러 서버가 동시에 뜨는 경우.** 서버 두 대가 동시에 `existsByCode` → 둘 다 "없음" → 둘 다 INSERT를 할 수 있다(2단계 05강의 극장 좌석 문제). 그래서 `code`에 **유니크 제약**이 있다. 둘째 서버는 기동에 실패하고 재시작하면 정상으로 뜬다. 지금은 서버가 한 대라 이 정도로 충분하고, 근본 해결은 Flyway(실행 기록 + 잠금)다.
3. **기준 데이터를 테스트에서 지우기.** `PetApiTest`는 매 테스트마다 반려동물과 회원을 지우지만 **종은 지우지 않는다.** 종은 서버가 뜰 때 한 번만 들어가기 때문에, 지우면 이후 테스트에서 종이 없어진다.
4. **이름을 바꾸고 싶을 때.** 지금 코드는 "코드가 없을 때만" 넣으므로, `"강아지"`를 `"개"`로 고쳐도 기존 DB에는 반영되지 않는다. 기준 데이터의 **변경**은 이 방식의 한계이고, Flyway 스크립트가 필요한 이유다.

## 5. 대안과 비교

| 방법 | DB 독립 | 한 번만 실행 보장 | 변경·삭제 | 지금 쓰기 |
| --- | --- | --- | --- | --- |
| `data.sql` | 문법 차이 있음 | 직접 만들어야 함 | 어렵다 | 테스트 DB와 문법 충돌 |
| Flyway | 스크립트마다 | 보장 | 새 스크립트로 | 별도 전환 작업 필요 |
| `ApplicationRunner` (선택) | 보장(JPA) | "없으면 넣기"로 흉내 | 어렵다 | 바로 가능 |
| enum | 해당 없음 | 해당 없음 | 코드 배포 | 외래키·속성 불가 |

## 직접 해 보기

1. 로컬 서버를 두 번 재시작하고 `GET /api/species`를 호출하자. 강아지가 한 줄뿐인지 확인하자. 로그에 "종 추가: DOG"가 몇 번 찍혔는가?
2. `DEFAULTS`에 `new Default("CAT", "고양이")`를 추가하고 재시작해 보자. 기존 강아지는 그대로이고 고양이만 추가되는가? 확인한 뒤 되돌리자(첫 월드는 강아지 하나다).
3. `existsByCode` 검사를 지우고 재시작해 보자. 어떤 예외로 서버가 멈추는가? 예외 이름에서 어떤 제약이 지켜 줬는지 찾아보자.
