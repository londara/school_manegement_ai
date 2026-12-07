-- req: FR-ADM-002/003, BR-050, BR-052, API §4.1, AMB-010 — roles, permission codes, default mapping.
-- Portable SQL (PostgreSQL + H2). Permissions can later be changed as data (API-REF-06).

-- role_rank: a user can only give roles with role_rank <= their own (BR-052)
insert into roles (id, code, name_kh, name_en, scope_type, role_rank) values
    (1, 'SUPER_ADMIN',      'អ្នកគ្រប់គ្រងប្រព័ន្ធ',          'Super admin',            'SYSTEM',   100),
    (2, 'MINISTRY_OFFICER', 'មន្ត្រីក្រសួង',                 'Ministry officer',       'NATIONAL', 80),
    (3, 'PROVINCE_OFFICER', 'មន្ត្រីមន្ទីរអប់រំ',              'Provincial officer',     'PROVINCE', 70),
    (4, 'DISTRICT_OFFICER', 'មន្ត្រីការិយាល័យអប់រំ',          'District officer',       'DISTRICT', 60),
    (5, 'SCHOOL_DIRECTOR',  'នាយកសាលា',                   'School director',        'SCHOOL',   50),
    (6, 'SCHOOL_ADMIN',     'បុគ្គលិករដ្ឋបាលសាលា',          'School admin staff',     'SCHOOL',   40),
    (7, 'TEACHER',          'គ្រូបង្រៀន',                   'Teacher',                'SCHOOL',   30),
    (8, 'PARENT',           'មាតាបិតា/អាណាព្យាបាល',        'Parent / guardian',      'SELF',     10),
    (9, 'STUDENT',          'សិស្ស',                       'Student',                'SELF',     10);

insert into permissions (id, code, description) values
    (1,  'SYSTEM_ADMIN',            'Manage reference data, roles, permissions'),
    (2,  'SCHOOL_MANAGE',           'Create / edit schools (super admin only, AMB-010)'),
    (3,  'USER_MANAGE',             'Create users, assign roles, reset passwords'),
    (4,  'STAFF_MANAGE',            'Staff records and school assignments'),
    (5,  'STUDENT_VIEW',            'View student records'),
    (6,  'STUDENT_EDIT',            'Create / edit students and guardians'),
    (7,  'STUDENT_SENSITIVE_VIEW',  'See ethnicity, disability, ID Poor details'),
    (8,  'CALENDAR_MANAGE',         'Academic years, semesters, assessment periods'),
    (9,  'CURRICULUM_MANAGE',       'Subjects, curriculum rules, mention rules'),
    (10, 'CLASS_MANAGE',            'Classes, enrollments, teaching assignments, promotion'),
    (11, 'ATTENDANCE_TAKE',         'Take attendance (teachers: assigned classes only)'),
    (12, 'ATTENDANCE_VIEW',         'View attendance'),
    (13, 'SCORE_ENTER',             'Enter scores (assigned class + subject only)'),
    (14, 'SCORE_APPROVE',           'Lock periods, calculate and publish results'),
    (15, 'RESULT_VIEW',             'View results and rankings'),
    (16, 'TRANSFER_MANAGE',         'Request / accept transfers'),
    (17, 'ANNOUNCEMENT_MANAGE',     'Create announcements'),
    (18, 'REPORT_VIEW_SCHOOL',      'School dashboards and statistics'),
    (19, 'REPORT_VIEW_DISTRICT',    'District dashboards and statistics'),
    (20, 'REPORT_VIEW_PROVINCE',    'Province dashboards and statistics'),
    (21, 'REPORT_VIEW_NATIONAL',    'National dashboards and statistics'),
    (22, 'AUDIT_VIEW',              'Read audit logs');

-- Super admin: every permission
insert into role_permissions (role_id, permission_id)
select r.id, p.id from roles r cross join permissions p where r.code = 'SUPER_ADMIN';

-- Other roles (API §4.1). Parents and students get no permissions: self-service access is
-- checked by their link to the student, not by permission codes.
insert into role_permissions (role_id, permission_id)
select r.id, p.id
from (values
    ('MINISTRY_OFFICER', 'STUDENT_VIEW'), ('MINISTRY_OFFICER', 'ATTENDANCE_VIEW'), ('MINISTRY_OFFICER', 'RESULT_VIEW'),
    ('MINISTRY_OFFICER', 'CURRICULUM_MANAGE'), ('MINISTRY_OFFICER', 'ANNOUNCEMENT_MANAGE'),
    ('MINISTRY_OFFICER', 'REPORT_VIEW_NATIONAL'), ('MINISTRY_OFFICER', 'REPORT_VIEW_PROVINCE'),
    ('MINISTRY_OFFICER', 'REPORT_VIEW_DISTRICT'), ('MINISTRY_OFFICER', 'REPORT_VIEW_SCHOOL'),

    ('PROVINCE_OFFICER', 'STUDENT_VIEW'), ('PROVINCE_OFFICER', 'ATTENDANCE_VIEW'), ('PROVINCE_OFFICER', 'RESULT_VIEW'),
    ('PROVINCE_OFFICER', 'ANNOUNCEMENT_MANAGE'), ('PROVINCE_OFFICER', 'REPORT_VIEW_PROVINCE'),
    ('PROVINCE_OFFICER', 'REPORT_VIEW_DISTRICT'), ('PROVINCE_OFFICER', 'REPORT_VIEW_SCHOOL'),

    ('DISTRICT_OFFICER', 'STUDENT_VIEW'), ('DISTRICT_OFFICER', 'ATTENDANCE_VIEW'), ('DISTRICT_OFFICER', 'RESULT_VIEW'),
    ('DISTRICT_OFFICER', 'ANNOUNCEMENT_MANAGE'), ('DISTRICT_OFFICER', 'REPORT_VIEW_DISTRICT'),
    ('DISTRICT_OFFICER', 'REPORT_VIEW_SCHOOL'),

    ('SCHOOL_DIRECTOR', 'USER_MANAGE'), ('SCHOOL_DIRECTOR', 'STAFF_MANAGE'), ('SCHOOL_DIRECTOR', 'STUDENT_VIEW'),
    ('SCHOOL_DIRECTOR', 'STUDENT_EDIT'), ('SCHOOL_DIRECTOR', 'STUDENT_SENSITIVE_VIEW'), ('SCHOOL_DIRECTOR', 'CALENDAR_MANAGE'),
    ('SCHOOL_DIRECTOR', 'CLASS_MANAGE'), ('SCHOOL_DIRECTOR', 'ATTENDANCE_TAKE'), ('SCHOOL_DIRECTOR', 'ATTENDANCE_VIEW'),
    ('SCHOOL_DIRECTOR', 'SCORE_APPROVE'), ('SCHOOL_DIRECTOR', 'RESULT_VIEW'), ('SCHOOL_DIRECTOR', 'TRANSFER_MANAGE'),
    ('SCHOOL_DIRECTOR', 'ANNOUNCEMENT_MANAGE'), ('SCHOOL_DIRECTOR', 'REPORT_VIEW_SCHOOL'), ('SCHOOL_DIRECTOR', 'AUDIT_VIEW'),

    ('SCHOOL_ADMIN', 'USER_MANAGE'), ('SCHOOL_ADMIN', 'STAFF_MANAGE'), ('SCHOOL_ADMIN', 'STUDENT_VIEW'),
    ('SCHOOL_ADMIN', 'STUDENT_EDIT'), ('SCHOOL_ADMIN', 'STUDENT_SENSITIVE_VIEW'), ('SCHOOL_ADMIN', 'CLASS_MANAGE'),
    ('SCHOOL_ADMIN', 'ATTENDANCE_TAKE'), ('SCHOOL_ADMIN', 'ATTENDANCE_VIEW'), ('SCHOOL_ADMIN', 'RESULT_VIEW'),
    ('SCHOOL_ADMIN', 'TRANSFER_MANAGE'), ('SCHOOL_ADMIN', 'ANNOUNCEMENT_MANAGE'), ('SCHOOL_ADMIN', 'REPORT_VIEW_SCHOOL'),

    ('TEACHER', 'STUDENT_VIEW'), ('TEACHER', 'ATTENDANCE_TAKE'), ('TEACHER', 'ATTENDANCE_VIEW'),
    ('TEACHER', 'SCORE_ENTER'), ('TEACHER', 'RESULT_VIEW')
) as v (role_code, permission_code)
join roles r on r.code = v.role_code
join permissions p on p.code = v.permission_code;
