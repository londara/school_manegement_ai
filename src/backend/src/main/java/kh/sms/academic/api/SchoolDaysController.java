package kh.sms.academic.api;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Set;
import kh.sms.academic.application.SchoolDaysService;
import kh.sms.academic.application.SchoolDaysService.SchoolCalendar;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 수업일 API: 수업 요일, 공휴일.
 * School days: the school week and national holidays.
 */
// req: S3-T05, PM decision 2026-12-07, FR-ATT-004
@Tag(name = "07 Academic calendar and curriculum", description = "Years, semesters, assessment periods, subjects, "
        + "curriculum, mention bands, school days and holidays (API-CAL, API-CUR)")
@RestController
@RequestMapping("/api/v1")
public class SchoolDaysController {

    /**
     * 수업 요일 변경 요청.
     * New school week.
     *
     * @param weekDays ISO days with classes (1 = Monday … 7 = Sunday)
     */
    public record WeekDaysRequest(@NotEmpty Set<Integer> weekDays) {
    }

    /**
     * 공휴일 추가 요청.
     * New holiday.
     *
     * @param date   date
     * @param nameKh Khmer name
     * @param nameEn English name
     */
    public record HolidayRequest(@NotNull LocalDate date, @NotBlank @Size(max = 150) String nameKh,
            @NotBlank @Size(max = 150) String nameEn) {
    }

    private final SchoolDaysService schoolDays;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param schoolDays school days service
     */
    public SchoolDaysController(SchoolDaysService schoolDays) {
        this.schoolDays = schoolDays;
    }

    /**
     * 수업 요일과 공휴일.
     * The school week and all holidays.
     *
     * @return the calendar
     */
    @GetMapping("/school-days")
    public SchoolCalendar calendar() {
        return schoolDays.calendar();
    }

    /**
     * 수업 요일 변경.
     * Changes the school week.
     *
     * @param body request
     * @return the calendar
     */
    @PutMapping("/school-days/week")
    public SchoolCalendar setWeek(@Valid @RequestBody WeekDaysRequest body) {
        return schoolDays.setWeekDays(body.weekDays());
    }

    /**
     * 공휴일 추가.
     * Adds a holiday.
     *
     * @param body request
     * @return 201 with the calendar
     */
    @PostMapping("/holidays")
    public ResponseEntity<SchoolCalendar> addHoliday(@Valid @RequestBody HolidayRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(schoolDays.addHoliday(body.date(), body.nameKh(), body.nameEn()));
    }

    /**
     * 공휴일 삭제.
     * Removes a holiday.
     *
     * @param id holiday ID
     * @return the calendar
     */
    @DeleteMapping("/holidays/{id}")
    public SchoolCalendar deleteHoliday(@PathVariable long id) {
        return schoolDays.deleteHoliday(id);
    }
}
