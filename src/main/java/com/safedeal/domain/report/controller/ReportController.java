package com.safedeal.domain.report.controller;

import com.safedeal.domain.report.dto.ReportCreateRequest;
import com.safedeal.domain.report.dto.ReportCreateResponse;
import com.safedeal.domain.report.service.ReportCommandService;
import com.safedeal.global.response.ApiResponse;
import com.safedeal.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class ReportController {

    private final ReportCommandService reportCommandService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReportCreateResponse> receive(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ReportCreateRequest request) {
        return ApiResponse.success(reportCommandService.receive(user.userId(), request));
    }

    @PatchMapping("/{reportId}/cancel")
    public ApiResponse<Void> cancel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String reportId) {
        reportCommandService.cancel(user.userId(), reportId);
        return ApiResponse.success();
    }
}
