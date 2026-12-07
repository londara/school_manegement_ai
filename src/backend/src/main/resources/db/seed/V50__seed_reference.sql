-- req: FR-ADM-008, DB design §7 — fixed starting data.
-- Portable SQL: runs on PostgreSQL (production) and on H2 (unit tests).
-- Grade names use Khmer digits (NFR-USE-05).

insert into education_levels (id, code, name_kh, name_en, first_grade, last_grade) values
    (1, 'PRIMARY',         'បឋមសិក្សា',               'Primary',         1, 6),
    (2, 'LOWER_SECONDARY', 'មធ្យមសិក្សាបឋមភូមិ',       'Lower Secondary', 7, 9),
    (3, 'UPPER_SECONDARY', 'មធ្យមសិក្សាទុតិយភូមិ',     'Upper Secondary', 10, 12);

insert into grades (id, level_id, name_kh, name_en) values
    (1,  1, 'ថ្នាក់ទី១',  'Grade 1'),
    (2,  1, 'ថ្នាក់ទី២',  'Grade 2'),
    (3,  1, 'ថ្នាក់ទី៣',  'Grade 3'),
    (4,  1, 'ថ្នាក់ទី៤',  'Grade 4'),
    (5,  1, 'ថ្នាក់ទី៥',  'Grade 5'),
    (6,  1, 'ថ្នាក់ទី៦',  'Grade 6'),
    (7,  2, 'ថ្នាក់ទី៧',  'Grade 7'),
    (8,  2, 'ថ្នាក់ទី៨',  'Grade 8'),
    (9,  2, 'ថ្នាក់ទី៩',  'Grade 9'),
    (10, 3, 'ថ្នាក់ទី១០', 'Grade 10'),
    (11, 3, 'ថ្នាក់ទី១១', 'Grade 11'),
    (12, 3, 'ថ្នាក់ទី១២', 'Grade 12');

-- Upper-secondary tracks (start grade still to confirm: EXT-003)
insert into tracks (id, code, name_kh, name_en) values
    (1, 'SCIENCE',        'ថ្នាក់វិទ្យាសាស្ត្រ',      'Science'),
    (2, 'SOCIAL_SCIENCE', 'ថ្នាក់វិទ្យាសាស្ត្រសង្គម', 'Social Science');

-- 24 provinces + the capital, with national gazetteer codes (12 = Phnom Penh)
insert into provinces (id, code, name_kh, name_en) values
    (1,  '01', 'បន្ទាយមានជ័យ', 'Banteay Meanchey'),
    (2,  '02', 'បាត់ដំបង',     'Battambang'),
    (3,  '03', 'កំពង់ចាម',     'Kampong Cham'),
    (4,  '04', 'កំពង់ឆ្នាំង',   'Kampong Chhnang'),
    (5,  '05', 'កំពង់ស្ពឺ',     'Kampong Speu'),
    (6,  '06', 'កំពង់ធំ',      'Kampong Thom'),
    (7,  '07', 'កំពត',        'Kampot'),
    (8,  '08', 'កណ្ដាល',      'Kandal'),
    (9,  '09', 'កោះកុង',      'Koh Kong'),
    (10, '10', 'ក្រចេះ',       'Kratie'),
    (11, '11', 'មណ្ឌលគិរី',    'Mondul Kiri'),
    (12, '12', 'ភ្នំពេញ',      'Phnom Penh'),
    (13, '13', 'ព្រះវិហារ',    'Preah Vihear'),
    (14, '14', 'ព្រៃវែង',      'Prey Veng'),
    (15, '15', 'ពោធិ៍សាត់',    'Pursat'),
    (16, '16', 'រតនគិរី',      'Ratanak Kiri'),
    (17, '17', 'សៀមរាប',      'Siem Reap'),
    (18, '18', 'ព្រះសីហនុ',    'Preah Sihanouk'),
    (19, '19', 'ស្ទឹងត្រែង',    'Stung Treng'),
    (20, '20', 'ស្វាយរៀង',     'Svay Rieng'),
    (21, '21', 'តាកែវ',       'Takeo'),
    (22, '22', 'ឧត្ដរមានជ័យ',  'Oddar Meanchey'),
    (23, '23', 'កែប',         'Kep'),
    (24, '24', 'ប៉ៃលិន',       'Pailin'),
    (25, '25', 'ត្បូងឃ្មុំ',     'Tboung Khmum');
