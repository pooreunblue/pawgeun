package org.example.pawgeun.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.example.pawgeun.member.domain.Member;
import org.example.pawgeun.member.repository.MemberRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * MemberService가 "중복"을 SQLState 23505로 판정한다는 가정을 실제 DB(H2, PostgreSQL)로 확인한다.
 * 이 가정이 틀리면 동시 가입 경합이 409가 아니라 500이 된다.
 */
@SpringBootTest
class MemberUniqueViolationTest {

    @Autowired MemberRepository memberRepository;

    @BeforeEach
    void clean() {
        memberRepository.deleteAll();
    }

    @Test
    void 이메일_유니크_위반의_원인_사슬에는_SQLState_23505가_있다() {
        memberRepository.saveAndFlush(Member.builder().email("dup@test.com").passwordHash("h").nickname("뭉치").build());

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                memberRepository.saveAndFlush(Member.builder().email("dup@test.com").passwordHash("h").nickname("뭉치").build()));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        String state = null;
        for (Throwable t = thrown; t != null && state == null; t = t.getCause()) {
            if (t instanceof SQLException sql) {
                state = sql.getSQLState();
            }
        }
        assertThat(state).isEqualTo("23505");
    }
}
