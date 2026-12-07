package kh.sms.classes.application;

import static kh.sms.classes.application.ClassService.fieldError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import kh.sms.audit.AuditEntry;
import kh.sms.audit.AuditService;
import kh.sms.classes.application.ClassService.ClassKey;
import kh.sms.shared.error.FieldErrorCode;
import kh.sms.shared.security.AccessGuard;
import kh.sms.shared.security.CurrentUsers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 수업 배정(학급·과목별 교사 1명)과 교사 홈.
 * Teaching assignments (one teacher per subject per class) and the teacher home screen.
 */
// req: FR-CLS-004, FR-CLS-006, API-CLS-10..12
@Service
public class TeachingService {

    /**
     * 학급 과목과 담당 교사 (교육과정 기준, 미배정 포함).
     * A subject of the class's curriculum with its teacher ({@code null} when nobody is assigned yet).
     *
     * @param subjectId   subject
     * @param subjectCode code
     * @param nameKh      subject Khmer name
     * @param nameEn      subject English name
     * @param staffId     teacher (staff ID) or {@code null}
     * @param staffName   teacher's name
     */
    public record SubjectTeacher(String subjectId, String subjectCode, String nameKh, String nameEn, String staffId,
            String staffName) {
    }

    /**
     * 교사 홈의 학급 1개.
     * One class on the teacher home screen.
     *
     * @param classId   class
     * @param className name
     * @param gradeId   grade
     * @param schoolId  school
     * @param homeroom  the teacher is the homeroom teacher
     * @param students  ACTIVE students
     * @param subjects  subjects the teacher teaches in this class
     */
    public record TeachingClass(String classId, String className, int gradeId, String schoolId, boolean homeroom,
            int students, List<SubjectRef> subjects) {
    }

    /**
     * 과목 참조.
     * Subject reference.
     *
     * @param subjectId subject
     * @param nameKh    Khmer name
     * @param nameEn    English name
     */
    public record SubjectRef(String subjectId, String nameKh, String nameEn) {
    }

    /**
     * 교사 홈.
     * Teacher home: the current year and the teacher's classes.
     *
     * @param academicYearId current year
     * @param classes        classes (homeroom first, then by grade and name)
     */
    public record TeacherHome(String academicYearId, List<TeachingClass> classes) {
    }

    /**
     * 배정 입력.
     * One assignment.
     *
     * @param subjectId subject
     * @param staffId   teacher
     */
    public record AssignmentInput(long subjectId, long staffId) {
    }

    private final JdbcClient jdbc;
    private final AccessGuard guard;
    private final AuditService audit;
    private final ClassService classes;

    /**
     * 생성자.
     * Creates the service.
     *
     * @param jdbc    JDBC client
     * @param guard   access guard
     * @param audit   audit log
     * @param classes class service
     */
    public TeachingService(JdbcClient jdbc, AccessGuard guard, AuditService audit, ClassService classes) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.audit = audit;
        this.classes = classes;
    }

    /**
     * 학급의 과목별 교사 (교육과정 과목 전체, 보고서 순서).
     * Teachers of each subject of the class's curriculum, in report order.
     *
     * @param classId class
     * @return subjects with teachers
     */
    // req: API-CLS-10
    @Transactional(readOnly = true)
    public List<SubjectTeacher> list(long classId) {
        guard.requireSchool(ClassService.STUDENT_VIEW, classes.key(classId).schoolId());
        return jdbc.sql("""
                        select s.id, s.code, s.name_kh, s.name_en, ta.staff_id, st.name_kh
                        from classes c
                        join curriculum_subjects cs on cs.academic_year_id = c.academic_year_id
                             and cs.grade_id = c.grade_id
                             and (cs.track_id = c.track_id or (cs.track_id is null and c.track_id is null))
                        join subjects s on s.id = cs.subject_id
                        left join teaching_assignments ta on ta.class_id = c.id and ta.subject_id = s.id
                        left join staff st on st.id = ta.staff_id
                        where c.id = ?
                        order by cs.sort_order, s.code""")
                .param(classId)
                .query((rs, n) -> new SubjectTeacher(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6)))
                .list();
    }

    /**
     * 학급 수업 배정 교체. 과목은 학급 교육과정에 있어야 하고 교사는 이 학교 근무자여야 함.
     * Replaces the teaching assignments of a class. Each subject must be in the class's curriculum and each
     * teacher must currently work at the school ({@code TEACHER_NOT_IN_SCHOOL}).
     *
     * @param classId class
     * @param items   assignments (one per subject)
     * @return subjects with teachers
     */
    // req: API-CLS-11, FR-CLS-004
    @Transactional
    public List<SubjectTeacher> replace(long classId, List<AssignmentInput> items) {
        ClassKey key = classes.key(classId);
        guard.requireSchool(ClassService.CLASS_MANAGE, key.schoolId());
        Set<Long> curriculum = new HashSet<>(list(classId).stream().map(t -> Long.valueOf(t.subjectId())).toList());
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            AssignmentInput in = items.get(i);
            if (!curriculum.contains(in.subjectId()) || !seen.add(in.subjectId())) {
                throw fieldError("items[" + i + "].subjectId", FieldErrorCode.INVALID_VALUE);
            }
            classes.requireWorksAtSchool(in.staffId(), key.schoolId());
        }
        List<String> before = summary(classId);
        jdbc.sql("delete from teaching_assignments where class_id = ?").param(classId).update();
        for (AssignmentInput in : items) {
            jdbc.sql("insert into teaching_assignments (class_id, school_id, subject_id, staff_id) values (?, ?, ?, ?)")
                    .param(classId).param(key.schoolId()).param(in.subjectId()).param(in.staffId()).update();
        }
        audit.record(AuditEntry.of("UPDATE", "teaching_assignments", classId, key.schoolId(),
                Map.of("items", before), Map.of("items", summary(classId))));
        return list(classId);
    }

    /**
     * 교사 홈: 현재 학년도의 내 학급(담임 + 수업)과 과목.
     * Teacher home: the caller's classes (homeroom and taught) and subjects in the current year. A user without
     * a staff record gets an empty list.
     *
     * @return the home data
     */
    // req: API-CLS-12, FR-CLS-006
    @Transactional(readOnly = true)
    public TeacherHome home() {
        long userId = CurrentUsers.require().userId();
        long year = classes.currentYear();
        Long staffId = jdbc.sql("select id from staff where user_id = ?").param(userId).query(Long.class).optional()
                .orElse(null);
        if (staffId == null) {
            return new TeacherHome(String.valueOf(year), List.of());
        }
        record Row(String classId, String className, int gradeId, String schoolId, boolean homeroom, int students,
                String subjectId, String nameKh, String nameEn) {
        }
        List<Row> rows = jdbc.sql("""
                        select c.id, c.name, c.grade_id, c.school_id, c.homeroom_staff_id = ?,
                               (select count(*) from enrollments e where e.class_id = c.id and e.status = 'ACTIVE'),
                               s.id, s.name_kh, s.name_en
                        from (select id from classes where homeroom_staff_id = ?
                              union select class_id from teaching_assignments where staff_id = ?) mine
                        join classes c on c.id = mine.id
                        left join teaching_assignments ta on ta.class_id = c.id and ta.staff_id = ?
                        left join subjects s on s.id = ta.subject_id
                        where c.academic_year_id = ?
                        order by c.grade_id, c.name, s.code""")
                // starts from the teacher's own classes (ix_classes_homeroom, ix_teaching_assignments_staff),
                // never from every class of the year nationwide
                .param(staffId).param(staffId).param(staffId).param(staffId).param(year)
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                        rs.getBoolean(5), rs.getInt(6), rs.getString(7), rs.getString(8), rs.getString(9)))
                .list();
        Map<String, TeachingClass> byClass = new LinkedHashMap<>();
        for (Row r : rows) {
            TeachingClass c = byClass.computeIfAbsent(r.classId(), id -> new TeachingClass(id, r.className(),
                    r.gradeId(), r.schoolId(), r.homeroom(), r.students(), new ArrayList<>()));
            if (r.subjectId() != null) {
                c.subjects().add(new SubjectRef(r.subjectId(), r.nameKh(), r.nameEn()));
            }
        }
        List<TeachingClass> result = new ArrayList<>(byClass.values());
        result.sort((a, b) -> Boolean.compare(b.homeroom(), a.homeroom()));
        return new TeacherHome(String.valueOf(year), result);
    }

    private List<String> summary(long classId) {
        return jdbc.sql("select subject_id, staff_id from teaching_assignments where class_id = ? order by subject_id")
                .param(classId).query((rs, n) -> rs.getLong(1) + ":" + rs.getLong(2)).list();
    }
}
