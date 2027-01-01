package com.example.coop_vsit_hub.report_management.service;

import com.example.coop_vsit_hub.report_management.dto.ReportFilter;
import com.example.coop_vsit_hub.report_management.dto.ReportFilterOptionsDto;
import com.example.coop_vsit_hub.report_management.dto.ReportSummaryDto;
import com.example.coop_vsit_hub.report_management.dto.VisitorReportItemDto;
import com.example.coop_vsit_hub.user_and_auth.dto.PageResponse;

public interface ReportService {

    ReportSummaryDto getReportSummary(ReportFilter filter);

    ReportFilterOptionsDto getFilterOptions();

    PageResponse<VisitorReportItemDto> getDetailedReport(ReportFilter filter, int page, int size);

    byte[] exportCsv(ReportFilter filter);

    byte[] exportExcel(ReportFilter filter);

    byte[] exportPdf(ReportFilter filter);
}
