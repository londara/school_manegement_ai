-- req: S4-T09, NFR-PERF-03, NFR-SCALE — found by the month-end score load test (S4-T09).
-- Saving a sheet reads, updates and deletes its scores by score_sheet_id, and the foreign key
-- (academic_year_id, score_sheet_id) needs an index too. Without one each lookup scanned the whole year partition
-- (360,000 rows for 100 schools: ~50 ms, twice per save; hundreds of millions of rows at national scale).
-- Created on the partitioned table, so every year partition (and every new one) gets it.
-- H2 copy: src/test/resources/db/h2/V71__scores_sheet_index.sql
create index ix_scores_sheet on scores (score_sheet_id, enrollment_id);
