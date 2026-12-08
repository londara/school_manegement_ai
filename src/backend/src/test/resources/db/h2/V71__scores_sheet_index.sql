-- req: S4-T09, NFR-PERF-03 — H2 copy of V71: index of the scores of a sheet.
create index ix_scores_sheet on scores (score_sheet_id, enrollment_id);
