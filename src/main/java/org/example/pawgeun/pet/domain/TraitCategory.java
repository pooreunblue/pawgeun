package org.example.pawgeun.pet.domain;

/** 습관·성격 기록의 분류. 7단계에서 대화 페르소나를 조립할 때 분류별로 묶어 쓴다. */
public enum TraitCategory {
    /** 성격. 예: 겁이 많지만 사람을 좋아한다 */
    PERSONALITY,
    /** 습관. 예: 산책 전에 꼭 한 바퀴 돈다 */
    HABIT,
    /** 좋아하는 것. 예: 고구마, 삑삑이 공 */
    FAVORITE,
    /** 말투(사용자가 상상하는). 예: 반말, 끝에 "멍"을 붙임 */
    SPEECH
}
