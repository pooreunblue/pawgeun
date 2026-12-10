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
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.pawgeun.global.entity.BaseTimeEntity;
import org.example.pawgeun.global.exception.BusinessException;
import org.example.pawgeun.global.exception.ErrorCode;
import org.example.pawgeun.global.validation.DomainPreconditions;
import org.example.pawgeun.member.domain.Member;

@Getter
@Entity
@Table(name = "pet", indexes = @Index(name = "idx_pet_member", columnList = "member_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Pet extends BaseTimeEntity {

    /** DTO의 @Size, 컬럼 길이, 엔티티 검사가 모두 이 상수를 쓴다. 한쪽만 바꿔서 어긋날 수 없다. */
    public static final int NAME_MAX_LENGTH = 20;
    public static final int BREED_MAX_LENGTH = 30;

    /**
     * DTO @Pattern용 정규식: 제어 문자(Unicode Cc: 줄바꿈, 탭, 널, C1)가 없는 문자열. 엔티티의
     * DomainPreconditions.requireNoControlChars(Character.isISOControl)와 같은 범위다.
     * 부정 문자 클래스라 줄바꿈과도 매치되어 (?s)가 필요 없다.
     */
    public static final String NO_CONTROL_CHARS = "[^\\p{Cc}]*";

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

    @Column(nullable = false, length = NAME_MAX_LENGTH)
    private String name;

    /** 품종. 모르면 비워 둔다. */
    @Column(length = BREED_MAX_LENGTH)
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
        // 회원과 종은 서버가 조회해서 넣는다. null이면 서버 버그이므로 400이 아니라 500이 되게 둔다.
        this.member = Objects.requireNonNull(member, "member");
        this.species = Objects.requireNonNull(species, "species");
        this.name = normalizeName(name);
        this.breed = normalizeBreed(breed);
        validateDates(birthDate, adoptedDate, passedDate, today);
        this.birthDate = birthDate;
        this.adoptedDate = adoptedDate;
        changePassedDate(passedDate);
    }

    /**
     * 부분 수정. null인 인자는 "보내지 않음 = 그대로 둠"이다.
     * 이별 날짜는 null로 지울 수 없으므로 clearPassedDate로 따로 받는다.
     * 검증에 실패하면 예외가 나고 객체는 하나도 바뀌지 않는다(새 값을 먼저 계산·검증한 뒤 대입). 롤백에 기대지 않는다.
     */
    public void update(String name, String breed, LocalDate birthDate, LocalDate adoptedDate,
                       LocalDate passedDate, boolean clearPassedDate, LocalDate today) {
        if (passedDate != null && clearPassedDate) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,
                    "passedDate와 clearPassedDate는 함께 보낼 수 없습니다.");
        }
        // 새 값을 먼저 계산하고 모든 검증을 마친 뒤에야 필드를 바꾼다. 검증에 실패한 객체가 반쯤 바뀐 채 남지 않는다.
        String nextName = name != null ? normalizeName(name) : this.name;
        String nextBreed = breed != null ? normalizeBreed(breed) : this.breed; // 빈 문자열을 보내면 품종을 지운다
        LocalDate nextBirthDate = birthDate != null ? birthDate : this.birthDate;
        LocalDate nextAdoptedDate = adoptedDate != null ? adoptedDate : this.adoptedDate;
        LocalDate nextPassedDate = clearPassedDate ? null : (passedDate != null ? passedDate : this.passedDate);
        validateDates(nextBirthDate, nextAdoptedDate, nextPassedDate, today);

        this.name = nextName;
        this.breed = nextBreed;
        this.birthDate = nextBirthDate;
        this.adoptedDate = nextAdoptedDate;
        changePassedDate(nextPassedDate);
    }

    /** 이별 날짜와 상태를 한 번에 바꾸는 유일한 통로. 둘이 어긋날 수 없다. */
    private void changePassedDate(LocalDate passedDate) {
        this.passedDate = passedDate;
        this.status = passedDate == null ? PetStatus.TOGETHER : PetStatus.PASSED;
    }

    private static void validateDates(LocalDate birthDate, LocalDate adoptedDate, LocalDate passedDate,
                                      LocalDate today) {
        // today는 서버가 넣는 값이다. null이면 서버 버그이므로 400이 아니라 500과 원인 이름이 남게 한다.
        Objects.requireNonNull(today, "today");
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

    /** 이름: 필수, 제어 문자 금지, 앞뒤 공백을 떼고, 길이는 떼낸 값으로 센다. DTO를 거치지 않는 경로에서도 지켜진다. */
    private static String normalizeName(String name) {
        DomainPreconditions.requireNoControlChars(name, "name");
        return DomainPreconditions.requireMaxLength(
                DomainPreconditions.requireText(name, "name"), "name", NAME_MAX_LENGTH);
    }

    /** 품종: 선택. 제어 문자 금지, 비어 있으면 null, 아니면 앞뒤 공백을 떼고 길이를 확인한다. */
    private static String normalizeBreed(String breed) {
        DomainPreconditions.requireNoControlChars(breed, "breed");
        return DomainPreconditions.requireMaxLength(blankToNull(breed), "breed", BREED_MAX_LENGTH);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
