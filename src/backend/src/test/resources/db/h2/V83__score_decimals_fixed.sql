-- req: MN-04 (release review), PM 2026-12 (results shown with 2 decimals)
-- Result figures are stored as numeric(.., 2) and printed with 2 decimals on the screens and in the report book.
-- The score_decimals setting rounds averages before ranking, so any other value would make the printed and the
-- ranked figures disagree. No API changes it; this check keeps it at 2.
update system_settings set setting_value = '2', updated_at = current_timestamp
where setting_key = 'score_decimals' and setting_value <> '2';

alter table system_settings
    add constraint ck_system_settings_score_decimals check (setting_key <> 'score_decimals' or setting_value = '2');
