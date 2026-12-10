package org.example.pawgeun.pet.domain;

/** 이별 날짜(passedDate)로 결정된다. 클라이언트가 직접 바꾸지 않는다. */
public enum PetStatus {
    /** 함께 지내는 중 (이별 준비) */
    TOGETHER,
    /** 무지개다리를 건넘 (이별 후) */
    PASSED
}
