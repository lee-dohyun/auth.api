package com.dh.auth.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code member_purge_tasks}(V19) — 아직 끝나지 않은 상품 쪽 개인정보 파기 요청 (gateway#446).
 *
 * <p>시도하기 전에 횟수를 올리고 다음 시각을 미뤄 두므로, 시도 도중 파드가 죽어도 그 시각이 되면 다시 집힌다.
 */
@Component
public class MemberPurgeTaskStore {

    public record Task(Long id, String keycloakUserId, int attempts) {
    }

    /** 재시도 간격: 1분에서 시작해 실패할 때마다 두 배, 최대 1시간. */
    private static final String CLAIM_SET = """
            UPDATE member_purge_tasks
               SET attempts = attempts + 1,
                   next_attempt_at = now() + LEAST(60 * power(2, LEAST(attempts, 10)), 3600) * interval '1 second'
            """;

    private final JdbcTemplate jdbc;

    public MemberPurgeTaskStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 회원 정보를 지우는 트랜잭션에 합류한다. 같은 회원의 요청이 동시에 오면 뒤엣것은 앞이 끝날 때까지 기다린다. */
    @Transactional
    public void enqueue(String keycloakUserId) {
        jdbc.update("""
                INSERT INTO member_purge_tasks (keycloak_user_id) VALUES (?)
                ON CONFLICT (keycloak_user_id) DO UPDATE SET attempts = 0, next_attempt_at = now()
                """, keycloakUserId);
    }

    /** 탈퇴 직후 즉시 처리용. */
    @Transactional
    public List<Task> claim(String keycloakUserId) {
        return jdbc.query(CLAIM_SET + " WHERE keycloak_user_id = ? RETURNING id, keycloak_user_id, attempts",
                MemberPurgeTaskStore::toTask, keycloakUserId);
    }

    @Transactional
    public List<Task> claimDue(int limit) {
        return jdbc.query(CLAIM_SET + """
                 WHERE id IN (SELECT id FROM member_purge_tasks
                               WHERE next_attempt_at <= now()
                               ORDER BY next_attempt_at
                               LIMIT ?
                                 FOR UPDATE SKIP LOCKED)
                RETURNING id, keycloak_user_id, attempts
                """, MemberPurgeTaskStore::toTask, limit);
    }

    /** 끝난 요청은 회원 식별자도 남기지 않도록 행을 지운다. */
    @Transactional
    public void complete(Long id) {
        jdbc.update("DELETE FROM member_purge_tasks WHERE id = ?", id);
    }

    @Transactional
    public void recordFailure(Long id, String error) {
        jdbc.update("UPDATE member_purge_tasks SET last_error = left(?, 500) WHERE id = ?", error, id);
    }

    private static Task toTask(ResultSet rs, int rowNum) throws SQLException {
        return new Task(rs.getLong("id"), rs.getString("keycloak_user_id"), rs.getInt("attempts"));
    }
}
