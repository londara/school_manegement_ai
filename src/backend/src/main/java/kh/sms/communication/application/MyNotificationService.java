package kh.sms.communication.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import kh.sms.shared.db.DbTime;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 앱 알림 (종 아이콘): 목록, 읽지 않은 수, 읽음 표시.
 * My in-app notifications (the bell): list newest first, unread counts (notifications and announcements), mark
 * read. Each user sees and marks only their own (also enforced by RLS on {@code notifications}).
 */
// req: FR-COM-002, API-COM-04, API-COM-05
@Service
public class MyNotificationService {

    static final int MAX_PAGE = 50;

    /**
     * 알림 1건.
     * One notification.
     *
     * @param id          ID
     * @param kind        kind (RESULTS_READY, …)
     * @param message     text
     * @param relatedType related record type or {@code null}
     * @param relatedId   related record or {@code null}
     * @param createdAt   when
     * @param read        read or not
     */
    public record Item(String id, String kind, String message, String relatedType, String relatedId,
            String createdAt, boolean read) {
    }

    /**
     * 목록 + 읽지 않은 수.
     * A page of notifications with the unread counts.
     *
     * @param items         notifications, newest first
     * @param unread        unread notifications (at most 99)
     * @param announcements announcements newer than my last look (at most 99)
     */
    public record Page(List<Item> items, int unread, int announcements) {
    }

    private final JdbcClient jdbc;
    private final AnnouncementService announcements;
    private final Clock clock;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc          JDBC client
     * @param announcements announcements (unread count)
     * @param clock         clock
     */
    public MyNotificationService(JdbcClient jdbc, AnnouncementService announcements, Clock clock) {
        this.jdbc = jdbc;
        this.announcements = announcements;
        this.clock = clock;
    }

    /**
     * 내 알림 (키셋 페이지).
     * My notifications, newest first (ix_notifications_in_app), with the unread counts.
     *
     * @param before only older than this ID, or {@code null}
     * @param limit  page size (at most 50)
     * @return the page
     */
    // req: API-COM-04
    @Transactional(readOnly = true)
    public Page list(Long before, int limit) {
        long me = CurrentUsers.require().userId();
        // the "older than" condition is added only when given: a null parameter has no type in PostgreSQL
        List<Item> items = jdbc.sql("select id, kind, message, related_type, related_id, created_at, read_at "
                        + "from notifications where user_id = :me and channel = 'IN_APP'"
                        + (before == null ? "" : " and id < :before") + " order by id desc limit :limit")
                .paramSource(new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                        .addValue("me", me).addValue("before", before)
                        .addValue("limit", Math.max(1, Math.min(limit, MAX_PAGE))))
                .query((rs, n) -> new Item(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getTimestamp(6).toInstant().toString(), rs.getTimestamp(7) != null))
                .list();
        // ix_notifications_unread; capped so a long-unread account stays one cheap query
        int unread = jdbc.sql("select count(*) from (select 1 from notifications where user_id = ? "
                + "and channel = 'IN_APP' and read_at is null limit 99) x").param(me).query(Integer.class).single();
        return new Page(items, unread, announcements.unreadForMe());
    }

    /**
     * 읽음 표시: ID 목록, 또는 전부 (공지 포함).
     * Marks notifications read: the given IDs, or everything (then also the announcements); or only the announcements.
     *
     * @param ids           IDs (ignored when {@code all})
     * @param all           mark everything read
     * @param announcements the announcements were seen (the "for me" list was opened, code review M3)
     */
    // req: API-COM-05, S6-T13 review M3
    @Transactional
    public void markRead(List<Long> ids, boolean all, boolean announcements) {
        long me = CurrentUsers.require().userId();
        Timestamp now = DbTime.timestamp(clock);
        if (announcements && !all) {
            jdbc.sql("update users set announcements_read_at = ? where id = ?").params(now, me).update();
        }
        if (all) {
            jdbc.sql("update notifications set read_at = ? where user_id = ? and channel = 'IN_APP' and read_at is null")
                    .params(now, me).update();
            jdbc.sql("update users set announcements_read_at = ? where id = ?").params(now, me).update();
            return;
        }
        if (ids != null && !ids.isEmpty()) {
            // only my own rows: another user's ID is silently ignored (no hint that it exists)
            jdbc.sql("update notifications set read_at = :now where user_id = :me and channel = 'IN_APP' "
                    + "and read_at is null and id in (:ids)")
                    .param("now", now).param("me", me).param("ids", ids).update();
        }
    }
}
