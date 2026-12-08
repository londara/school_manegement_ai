package kh.sms.attendance.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import kh.sms.attendance.application.AttendanceService;
import kh.sms.attendance.application.AttendanceService.DailyStatus;
import kh.sms.attendance.application.AttendanceService.Mark;
import kh.sms.attendance.application.AttendanceService.MonthSummary;
import kh.sms.attendance.application.AttendanceService.Sheet;
import kh.sms.attendance.application.AttendanceService.StudentAttendance;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 출결 API.
 * Attendance endpoints (API §9.11). Never cached while being entered.
 */
// req: FR-ATT-001..006, API-ATT-01..05
@Tag(name = "14 Attendance", description = "Attendance sheet per class and day, director's daily status, "
        + "student history, monthly totals (API-ATT)")
@RestController
@RequestMapping("/api/v1")
public class AttendanceController {

    /**
     * 결석·지각 1명.
     * One late or absent student.
     *
     * @param enrollmentId enrollment from the sheet
     * @param status       LATE, ABSENT_PERMISSION or ABSENT_NO_PERMISSION
     * @param note         optional note
     */
    public record AbsenceRow(@NotNull Long enrollmentId, @NotBlank String status, @Size(max = 200) String note) {
    }

    /**
     * 출결 저장 요청 (출석 학생은 보내지 않음).
     * Save request: only the late / absent students; everyone else is present.
     *
     * @param version  version from the sheet (required when attendance was already taken)
     * @param absences late / absent students
     */
    public record SaveRequest(Integer version, @NotNull @Size(max = 200) List<@Valid AbsenceRow> absences) {
    }

    private final AttendanceService attendance;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param attendance attendance service
     */
    public AttendanceController(AttendanceService attendance) {
        this.attendance = attendance;
    }

    /**
     * 출결표.
     * The attendance sheet of a class on a date.
     *
     * @param classId class
     * @param date    date (yyyy-MM-dd)
     * @return the sheet
     */
    // req: API-ATT-01
    @GetMapping("/classes/{classId}/attendance")
    public Sheet sheet(@PathVariable long classId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return attendance.sheet(classId, date);
    }

    /**
     * 출결 저장 (Idempotency-Key 권장).
     * Saves the sheet; send an {@code Idempotency-Key} header so a repeated tap on a bad connection is harmless.
     *
     * @param classId class
     * @param date    date
     * @param body    request
     * @return the saved sheet
     */
    // req: API-ATT-02
    @PutMapping("/classes/{classId}/attendance")
    public Sheet save(@PathVariable long classId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody SaveRequest body) {
        return attendance.save(classId, date, body.version(), body.absences().stream()
                .map(a -> new Mark(a.enrollmentId(), a.status(), a.note())).toList());
    }

    /**
     * 교장 일일 현황.
     * Director's daily status of a school.
     *
     * @param schoolId school
     * @param date     date
     * @return the status
     */
    // req: API-ATT-03
    @GetMapping("/schools/{schoolId}/attendance/daily")
    public DailyStatus daily(@PathVariable long schoolId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return attendance.daily(schoolId, date);
    }

    /**
     * 학생 기간 출결.
     * A student's absences and late arrivals in a date range (at most one year).
     *
     * @param studentId student
     * @param from      first day
     * @param to        last day
     * @return marks and totals
     */
    // req: API-ATT-04
    @GetMapping("/students/{studentId}/attendance")
    public StudentAttendance student(@PathVariable long studentId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return attendance.student(studentId, from, to);
    }

    /**
     * 학급 월 합계.
     * Monthly totals of a class.
     *
     * @param classId class
     * @param month   month (yyyy-MM)
     * @return the summary
     */
    // req: API-ATT-05
    @GetMapping("/classes/{classId}/attendance/summary")
    public MonthSummary month(@PathVariable long classId, @RequestParam YearMonth month) {
        return attendance.month(classId, month);
    }
}
