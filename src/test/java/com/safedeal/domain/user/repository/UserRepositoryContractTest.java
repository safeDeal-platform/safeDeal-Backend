package com.safedeal.domain.user.repository;

import com.safedeal.domain.user.entity.User;
import com.safedeal.testsupport.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class UserRepositoryContractTest extends IntegrationTestSupport {

    private static final String EMAIL = "user-contract@safedeal.test";
    private static final String NICKNAME = "유저계약회원";

    @Autowired
    UserRepository userRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    EntityManager entityManager;

    private Long userId;

    @BeforeEach
    void saveMember() {
        userId = userRepository.saveAndFlush(User.createLocal(EMAIL, "hash", NICKNAME)).getId();
        entityManager.clear();
    }

    @Test
    @DisplayName("권한과 계정 상태는 순번이 아니라 이름으로 저장한다")
    void roleAndStatusAreStoredByName() {
        assertThat(jdbcTemplate.queryForMap("SELECT role, status FROM users WHERE id = ?", userId))
                .containsOnly(Map.entry("role", "USER"), Map.entry("status", "ACTIVE"));
    }

    @Test
    @DisplayName("탈퇴한 회원은 로그인·점수 반영·비밀번호 재설정 조회에 나오지 않는다 (AUTH-2·AUTH-7·TRS-2)")
    void withdrawnMemberIsNotFound() {
        withdraw();

        assertThat(userRepository.findByEmailAndDeletedAtIsNull(EMAIL)).isEmpty();
        assertThat(userRepository.findByIdAndDeletedAtIsNull(userId)).isEmpty();
        assertThat(userRepository.findForTrustScoreUpdate(userId)).isEmpty();
        assertThat(userRepository.findForPasswordResetUpdate(userId)).isEmpty();
    }

    @Test
    @DisplayName("탈퇴한 회원의 이메일과 닉네임도 중복 검사에 걸린다 — DB의 UNIQUE와 범위가 같다 (AUTH-1, AUTH-M02)")
    void withdrawnMemberStillHoldsEmailAndNickname() {
        withdraw();

        assertThat(userRepository.existsByEmail(EMAIL)).isTrue();
        assertThat(userRepository.existsByNickname(NICKNAME)).isTrue();
    }

    @Test
    @DisplayName("신뢰도 점수를 반영할 때는 회원 행을 잠그고 읽는다 (TRS-2)")
    void trustScoreUpdateLocksRow() {
        assertThat(entityManager.getLockMode(userRepository.findForTrustScoreUpdate(userId).orElseThrow()))
                .isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    @DisplayName("비밀번호 재설정 링크를 만들고 쓸 때는 회원 행을 잠그고 읽는다 (AUTH-7)")
    void passwordResetLocksRow() {
        assertThat(entityManager.getLockMode(userRepository.findForPasswordResetUpdate(userId).orElseThrow()))
                .isEqualTo(LockModeType.PESSIMISTIC_WRITE);
    }

    private void withdraw() {
        assertThat(jdbcTemplate.update("UPDATE users SET deleted_at = NOW() WHERE id = ?", userId)).isOne();
    }
}
