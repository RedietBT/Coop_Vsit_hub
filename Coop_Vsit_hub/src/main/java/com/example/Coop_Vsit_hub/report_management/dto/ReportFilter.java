package com.example.coop_vsit_hub.report_management.dto;

import com.example.coop_vsit_hub.visit_management.enums.VisitStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.Instant;

/**
 * Filter criteria shared by the on-screen report, its summary, and every export,
 * so that all of them always describe the same set of records.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportFilter {

    public enum DateBasis {
        /** When the visit takes place: scheduled start, else check-in, else creation time. */
        VISIT,
        /** When the record was created. */
        CREATED
    }

    private String search;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant startDate;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant endDate;

    private DateBasis dateBasis;
    private String department;
    private String room;
    private String engagementType;
    private VisitStatus status;
}
