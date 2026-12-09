package org.example.pawgeun.pet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.pawgeun.global.entity.BaseTimeEntity;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.member.domain.Member;

@Getter
@Entity
@Table(name = "pet", indexes = @Index(name = "idx_pet_member", columnList = "member_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Pet extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 소유자. LAZY: 반려동물을 읽을 때마다 회원까지 같이 읽지 않는다. */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "species_id", nullable = false)
    private Species species;

    @Column(nullable = false, length = 20)
    private String name;

    /** 품종. 모르면 비워 둔다. */
    @Column(length = 30)
    private String breed;

    private LocalDate birthDate;

    private LocalDate adoptedDate;

    /** null이면 함께 지내는 중. */
    private LocalDate passedDate;

    /** passedDate와 항상 함께 바뀐다(changePassedDate). 직접 대입하는 곳이 없다. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PetStatus status;

    public Pet(Member member, Species species, String name, String breed,
               LocalDate birthDate, LocalDate adoptedDate, LocalDate passedDate, LocalDate today) {
        this.member = member;
        this.species = species;
        this.name = requireText(name, "name");
        this.breed = blankToNull(breed);
        this.birthDate = birthDate;
        this.adoptedDate = adoptedDate;
        changePassedDate(passedDate);
        validateDates(today);
    }

    /**
     * 부분 수정. null인 인자는 "보내지 않음 = 그대로 둠"이다.
     * 이별 날짜는 null로 지울 수 없으므로 clearPassedDate로 따로 받는다.
     * 검증에 실패하면 예외가 나고, 트랜잭션이 롤백되어 바뀐 값은 DB에 반영되지 않는다.
     */
    public void update(String name, String breed, LocalDate birthDate, LocalDate adoptedDate,
                       LocalDate passedDate, boolean clearPassedDate, LocalDate today) {
        if (passedDate != null && clearPassedDate) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    "passedDate와 clearPassedDate는 함께 보낼 수 없습니다.");
        }
        if (name != null) {
            this.name = requireText(name, "name");
        }
        if (breed != null) {
            this.breed = blankToNull(breed); // 빈 문자열을 보내면 품종을 지운다
        }
        if (birthDate != null) {
            this.birthDate = birthDate;
        }
        if (adoptedDate != null) {
            this.adoptedDate = adoptedDate;
        }
        if (clearPassedDate) {
            changePassedDate(null);
        } else if (passedDate != null) {
            changePassedDate(passedDate);
        }
        validateDates(today);
    }

    /** 이별 날짜와 상태를 한 번에 바꾸는 유일한 통로. 둘이 어긋날 수 없다. */
    private void changePassedDate(LocalDate passedDate) {
        this.passedDate = passedDate;
        this.status = passedDate == null ? PetStatus.TOGETHER : PetStatus.PASSED;
    }

    private void validateDates(LocalDate today) {
        requireNotFuture(birthDate, "birthDate", today);
        requireNotFuture(adoptedDate, "adoptedDate", today);
        requireNotFuture(passedDate, "passedDate", today);
        requireNotBefore(adoptedDate, "adoptedDate", birthDate, "birthDate");
        requireNotBefore(passedDate, "passedDate", birthDate, "birthDate");
        requireNotBefore(passedDate, "passedDate", adoptedDate, "adoptedDate");
    }

    private static void requireNotFuture(LocalDate date, String field, LocalDate today) {
        if (date != null && date.isAfter(today)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, field + "는 오늘 이후일 수 없습니다.");
        }
    }

    /** later가 earlier보다 앞서면 안 된다. 같은 날은 허용한다(태어난 날 입양 등). */
    private static void requireNotBefore(LocalDate later, String laterField,
                                         LocalDate earlier, String earlierField) {
        if (later != null && earlier != null && later.isBefore(earlier)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    laterField + "는 " + earlierField + "보다 앞설 수 없습니다.");
        }
    }

    /**
     * 이름은 비어 있을 수 없다. DTO 검증을 거치지 않는 경로(다른 서비스, 테스트)에서도 지켜지도록 엔티티가 마지막으로 확인한다.
     * isBlank()와 strip()은 같은 공백 정의(Character.isWhitespace)를 쓴다.
     */
    static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, field + "는 비어 있을 수 없습니다.");
        }
        return value.strip();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
