-- H2 copy of V77: H2 has no expression or partial indexes. lower(username) is not indexed here (the unit tests do
-- not need it); the related-messages index is a plain one.
create index ix_notifications_related_pending on notifications (related_type, related_id);
