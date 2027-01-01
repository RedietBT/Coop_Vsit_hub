package com.example.coop_vsit_hub.report_management.dto;

import java.util.List;

/** Departments and rooms that occur in visit records, i.e. values that can actually match. */
public record ReportFilterOptionsDto(List<String> departments, List<String> rooms) {
}
