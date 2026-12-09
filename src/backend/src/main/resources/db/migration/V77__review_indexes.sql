-- req: S6-T13 code review M4 and M2, NFR-PERF (10,000+ schools: every query by index)
-- Login (AccountRepository) and password reset (PasswordResetService, a public endpoint) find a user by
-- lower(username). The only index was the plain unique one on username, so each of those lookups read the whole
-- users table (millions of rows at national scale). Not unique on purpose: uniqueness without case is already
-- checked by the application, and a unique index would fail on any old pair that differs only in case.
create index if not exists ix_users_username_lower on users (lower(username));

-- S6-T13 code review M2: removing an announcement or withdrawing results cancels its waiting Telegram messages
-- (NotificationRepository.cancelRelatedAfterCommit). Partial: only waiting rows, so it stays small.
create index if not exists ix_notifications_related_pending on notifications (related_type, related_id)
    where status = 'PENDING';
