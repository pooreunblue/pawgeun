package org.example.pawgeun.pet.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.pawgeun.global.entity.BaseTimeEntity;

/** 종(강아지, 고양이...). 기준 데이터라 사용자가 만들지 않고 SpeciesInitializer가 넣는다. */
@Getter
@Entity
@Table(name = "species")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Species extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 클라이언트가 쓰는 고정 식별자. DB id는 환경마다 다를 수 있어 외부에 쓰지 않는다. */
    @Column(nullable = false, unique = true, length = 20)
    private String code;

    @Column(nullable = false, length = 30)
    private String name;

    public Species(String code, String name) {
        this.code = code;
        this.name = name;
    }
}
