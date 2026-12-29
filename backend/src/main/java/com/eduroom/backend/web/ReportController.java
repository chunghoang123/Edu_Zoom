package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.AttendanceReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
@Tag(name = "Báo cáo", description = "Báo cáo điểm danh theo lớp/học sinh và khoảng thời gian")
public class ReportController {

    private final AttendanceReportService reportService;

    public ReportController(AttendanceReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/attendance/classes/{classId}")
    @Operation(summary = "Báo cáo điểm danh của lớp (FR-RPT-01); học sinh chỉ thấy dòng của mình")
    public AttendanceReportService.ClassAttendanceReport byClass(
            @PathVariable long classId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reportService.byClass(classId, from, to, CurrentUser.require());
    }

    @GetMapping("/attendance/students/{studentId}")
    @Operation(summary = "Báo cáo điểm danh của một học sinh (giáo viên lớp đó hoặc chính học sinh)")
    public AttendanceReportService.StudentAttendanceReport byStudent(
            @PathVariable long studentId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reportService.byStudent(studentId, from, to, CurrentUser.require());
    }
}
