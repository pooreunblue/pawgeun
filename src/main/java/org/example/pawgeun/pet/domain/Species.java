package org.example.pawgeun.pet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.pawgeun.global.entity.BaseTimeEntity;
import org.example.pawgeun.global.validation.DomainPreconditions;

/** 종(강아지, 고양이...). 기준 데이터라 사용자가 만들지 않고 SpeciesInitializer가 넣는다. */
@Getter
@Entity
@Table(name = "species")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Species extends BaseTimeEntity {

    /** 컬럼 길이와 요청 DTO의 @Size가 함께 쓴다. 한쪽만 바꿔서 어긋날 수 없다. */
    public static final int CODE_MAX_LENGTH = 20;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 클라이언트가 쓰는 고정 식별자. DB id는 환경마다 다를 수 있어 외부에 쓰지 않는다. */
    @Column(nullable = false, unique = true, length = CODE_MAX_LENGTH)
    private String code;

    @Column(nullable = false, length = 30)
    private String name;

    public Species(String code, String name) {
        this.code = normalizeCode(code);
        this.name = name;
    }

    /**
     * 종 코드는 대문자로 저장한다. 요청의 " dog "도 "DOG"로 찾게 한다.
     * PostgreSQL은 문자열 비교에서 대소문자를 구분하므로 정규화하지 않으면 "dog"는 "없는 종"이 된다.
     * Locale.ROOT: 터키어 로케일에서 "i".toUpperCase()가 "İ"가 되는 것을 막는다.
     */
    public static String normalizeCode(String code) {
        // 제어 문자 금지: strip()은 널 문자를 지우지 않고, 널 문자가 검색 조건 파라미터로 가면 PostgreSQL이 500을 낸다.
        // 등록(조회)과 생성자가 모두 이 메서드를 거치므로 여기서 두 경로를 함께 막는다.
        DomainPreconditions.requireNoControlChars(code, "speciesCode");
        return code == null ? null : code.strip().toUpperCase(Locale.ROOT);
    }
}
