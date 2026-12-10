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
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.pawgeun.global.entity.BaseTimeEntity;
import org.example.pawgeun.global.validation.DomainPreconditions;

/**
 * 습관·성격 한 줄. Pet → PetTrait 방향의 컬렉션은 두지 않는다(단방향).
 * 목록 교체는 PetTraitService가 일괄 삭제 후 새로 저장한다.
 */
@Getter
@Entity
@Table(name = "pet_trait", indexes = @Index(name = "idx_pet_trait_pet", columnList = "pet_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PetTrait extends BaseTimeEntity {

    public static final int MAX_COUNT = 30;
    public static final int MAX_CONTENT_LENGTH = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pet_id", nullable = false)
    private Pet pet;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TraitCategory category;

    @Column(nullable = false, length = MAX_CONTENT_LENGTH)
    private String content;

    public PetTrait(Pet pet, TraitCategory category, String content) {
        this.pet = Objects.requireNonNull(pet, "pet"); // 서버가 넣는 값. null이면 서버 버그(500)
        this.category = DomainPreconditions.requireNonNull(category, "category"); // 클라이언트 입력(400)
        // 제어 문자 금지: 널 문자는 PostgreSQL이 저장하지 못해 500이 나고, 줄바꿈은 7단계 프롬프트 구분자를 흉내 낼 수 있다.
        // 넓히는 것은 쉽지만 좁히는 것은 저장된 값과 충돌하므로 엄격하게 시작한다(필요하면 7단계에서 완화).
        DomainPreconditions.requireNoControlChars(content, "content");
        this.content = DomainPreconditions.requireMaxLength(
                DomainPreconditions.requireText(content, "content"), "content", MAX_CONTENT_LENGTH);
    }
}
