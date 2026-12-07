package kh.sms.classes.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import kh.sms.classes.application.ClassService;
import kh.sms.classes.application.ClassService.ClassDetail;
import kh.sms.classes.application.ClassService.ClassList;
import kh.sms.classes.application.ClassService.ClassStudent;
import kh.sms.classes.application.ClassService.ClassValues;
import kh.sms.classes.application.ClassService.EnrollmentChange;
import kh.sms.classes.application.TeachingService;
import kh.sms.classes.application.TeachingService.AssignmentInput;
import kh.sms.classes.application.TeachingService.SubjectTeacher;
import kh.sms.classes.application.TeachingService.TeacherHome;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 학급·등록·수업 배정·교사 홈 API.
 * Classes, enrollments, teaching assignments and teacher home (API §9.10).
 */
// req: FR-CLS-001..004, FR-CLS-006, API-CLS-01..08, API-CLS-10..12
@Tag(name = "11 Classes", description = "Classes, enrollments, teaching assignments, teacher home (API-CLS)")
@RestController
@RequestMapping("/api/v1")
public class ClassController {

    /**
     * 학급 생성 요청.
     * New class.
     *
     * @param academicYearId year
     * @param gradeId        grade
     * @param trackId        track (grades 10–12)
     * @param name           name
     * @param shift          MORNING / AFTERNOON / FULL_DAY
     * @param homeroomId     homeroom teacher (staff ID)
     * @param room           room
     */
    public record CreateClassRequest(@NotNull Long academicYearId, @NotNull Integer gradeId, Integer trackId,
            @NotBlank @Size(max = 50) String name, String shift, Long homeroomId, @Size(max = 30) String room) {
    }

    /**
     * 학급 수정 요청.
     * Class update.
     *
     * @param version       version the client saw
     * @param name          name
     * @param shift         shift
     * @param homeroomId    homeroom teacher
     * @param clearHomeroom remove the homeroom teacher
     * @param room          room
     */
    public record UpdateClassRequest(@NotNull Integer version, @Size(min = 1, max = 50) String name, String shift,
            Long homeroomId, Boolean clearHomeroom, @Size(max = 30) String room) {
    }

    /**
     * 등록 요청.
     * Enrollment request.
     *
     * @param studentIds students
     * @param enrolledOn first day (default today)
     * @param isRepeater repeating the grade
     */
    public record EnrollRequest(@NotEmpty @Size(max = 200) List<@NotNull Long> studentIds, LocalDate enrolledOn,
            Boolean isRepeater) {
    }

    /**
     * 등록 변경 요청.
     * Enrollment change.
     *
     * @param version     version the client saw
     * @param status      DROPPED_OUT or COMPLETED
     * @param leftOn      date the student left
     * @param leaveReason reason (required for DROPPED_OUT)
     * @param isRepeater  repeater flag
     */
    public record ChangeEnrollmentRequest(@NotNull Integer version, String status, LocalDate leftOn,
            @Size(max = 300) String leaveReason, Boolean isRepeater) {
    }

    /**
     * 이동 요청.
     * Move request.
     *
     * @param classId target class
     */
    public record MoveRequest(@NotNull Long classId) {
    }

    /**
     * 수업 배정 1행.
     * One teaching assignment.
     *
     * @param subjectId subject
     * @param staffId   teacher
     */
    public record AssignmentRow(@NotNull Long subjectId, @NotNull Long staffId) {
    }

    /**
     * 수업 배정 교체 요청.
     * Teaching assignments of a class.
     *
     * @param items assignments
     */
    public record AssignmentsRequest(@NotNull List<@Valid AssignmentRow> items) {
    }

    private final ClassService classes;
    private final TeachingService teaching;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param classes  class service
     * @param teaching teaching service
     */
    public ClassController(ClassService classes, TeachingService teaching) {
        this.classes = classes;
        this.teaching = teaching;
    }

    /**
     * 학교 학급 목록.
     * Classes of a school.
     *
     * @param schoolId       school
     * @param academicYearId year (default: current)
     * @return classes
     */
    // req: API-CLS-01
    @GetMapping("/schools/{schoolId}/classes")
    public ClassList list(@PathVariable long schoolId, @RequestParam(required = false) Long academicYearId) {
        return classes.list(schoolId, academicYearId);
    }

    /**
     * 학급 생성.
     * Creates a class.
     *
     * @param schoolId school
     * @param body     request
     * @return 201 with the class
     */
    // req: API-CLS-03
    @PostMapping("/schools/{schoolId}/classes")
    public ResponseEntity<ClassDetail> create(@PathVariable long schoolId, @Valid @RequestBody CreateClassRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(classes.create(schoolId, new ClassValues(
                body.academicYearId(), body.gradeId(), body.trackId(), body.name(), body.shift(), body.homeroomId(),
                false, body.room())));
    }

    /**
     * 학급 상세.
     * Class details.
     *
     * @param classId class
     * @return details
     */
    // req: API-CLS-02
    @GetMapping("/classes/{classId}")
    public ClassDetail get(@PathVariable long classId) {
        return classes.get(classId);
    }

    /**
     * 학급 수정.
     * Updates a class.
     *
     * @param classId class
     * @param body    request
     * @return the class
     */
    // req: API-CLS-04
    @PatchMapping("/classes/{classId}")
    public ClassDetail update(@PathVariable long classId, @Valid @RequestBody UpdateClassRequest body) {
        return classes.update(classId, body.version(), new ClassValues(null, null, null, body.name(), body.shift(),
                body.homeroomId(), Boolean.TRUE.equals(body.clearHomeroom()), body.room()));
    }

    /**
     * 학급 학생.
     * Students of a class.
     *
     * @param classId class
     * @return students
     */
    // req: API-CLS-05
    @GetMapping("/classes/{classId}/students")
    public List<ClassStudent> students(@PathVariable long classId) {
        return classes.students(classId);
    }

    /**
     * 학생 등록.
     * Enrolls students.
     *
     * @param classId class
     * @param body    request
     * @return 201 with the class's students
     */
    // req: API-CLS-06
    @PostMapping("/classes/{classId}/enrollments")
    public ResponseEntity<List<ClassStudent>> enroll(@PathVariable long classId,
            @Valid @RequestBody EnrollRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED).body(classes.enroll(classId, body.studentIds(),
                body.enrolledOn(), Boolean.TRUE.equals(body.isRepeater())));
    }

    /**
     * 등록 변경.
     * Changes an enrollment.
     *
     * @param enrollmentId enrollment
     * @param body         request
     * @return the class's students
     */
    // req: API-CLS-07
    @PatchMapping("/enrollments/{enrollmentId}")
    public List<ClassStudent> change(@PathVariable long enrollmentId,
            @Valid @RequestBody ChangeEnrollmentRequest body) {
        return classes.change(enrollmentId, body.version(), new EnrollmentChange(body.status(), body.leftOn(),
                body.leaveReason(), body.isRepeater()));
    }

    /**
     * 학급 이동.
     * Moves a student to another class.
     *
     * @param enrollmentId enrollment
     * @param body         request
     * @return the target class's students
     */
    // req: API-CLS-08
    @PostMapping("/enrollments/{enrollmentId}/move")
    public List<ClassStudent> move(@PathVariable long enrollmentId, @Valid @RequestBody MoveRequest body) {
        return classes.move(enrollmentId, body.classId());
    }

    /**
     * 과목별 교사.
     * Teachers per subject.
     *
     * @param classId class
     * @return subjects with teachers
     */
    // req: API-CLS-10
    @GetMapping("/classes/{classId}/teaching-assignments")
    public List<SubjectTeacher> teachers(@PathVariable long classId) {
        return teaching.list(classId);
    }

    /**
     * 과목별 교사 교체.
     * Replaces the teachers of a class.
     *
     * @param classId class
     * @param body    request
     * @return subjects with teachers
     */
    // req: API-CLS-11
    @PutMapping("/classes/{classId}/teaching-assignments")
    public List<SubjectTeacher> replaceTeachers(@PathVariable long classId,
            @Valid @RequestBody AssignmentsRequest body) {
        return teaching.replace(classId, body.items().stream()
                .map(r -> new AssignmentInput(r.subjectId(), r.staffId())).toList());
    }

    /**
     * 교사 홈.
     * Teacher home.
     *
     * @return my classes and subjects
     */
    // req: API-CLS-12
    @GetMapping("/me/teaching")
    public TeacherHome home() {
        return teaching.home();
    }
}
