package com.example.coop_vsit_hub.report_management.service;

import com.example.coop_vsit_hub.feedback_management.model.VisitFeedback;
import com.example.coop_vsit_hub.feedback_management.repository.VisitFeedbackRepository;
import com.example.coop_vsit_hub.report_management.dto.ReportFilter;
import com.example.coop_vsit_hub.report_management.dto.ReportFilterOptionsDto;
import com.example.coop_vsit_hub.report_management.dto.ReportSummaryDto;
import com.example.coop_vsit_hub.report_management.dto.VisitorReportItemDto;
import com.example.coop_vsit_hub.room_booking_management.enums.RoomBookingStatus;
import com.example.coop_vsit_hub.room_booking_management.model.RoomBooking;
import com.example.coop_vsit_hub.room_booking_management.repository.RoomBookingRepository;
import com.example.coop_vsit_hub.user_and_auth.dto.PageResponse;
import com.example.coop_vsit_hub.user_and_auth.model.User;
import com.example.coop_vsit_hub.visit_management.enums.VisitStatus;
import com.example.coop_vsit_hub.visit_management.enums.VisitType;
import com.example.coop_vsit_hub.visit_management.model.Organization;
import com.example.coop_vsit_hub.visit_management.model.Visit;
import com.example.coop_vsit_hub.visit_management.repository.VisitRepository;
import jakarta.persistence.criteria.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
public class ReportServiceImpl implements ReportService {

    private final VisitRepository visitRepository;
    private final VisitFeedbackRepository feedbackRepository;
    private final RoomBookingRepository roomBookingRepository;

    private final ReportExportRenderer exportRenderer;

    private static final Sort LATEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");
    private static final int LOOKUP_BATCH_SIZE = 1000;
    private static final Set<VisitStatus> NEVER_AUTO_COMPLETED =
            EnumSet.of(VisitStatus.CANCELLED, VisitStatus.REJECTED, VisitStatus.DRAFT);
    private static final List<String> SEARCHED_VISIT_FIELDS = List.of(
            "visitCode", "title", "visitObjective",
            "visitorFirstName", "visitorMiddleName", "visitorSurname", "visitorPhone", "visitorEmail",
            "individualGuestFirstName", "individualGuestMiddleName", "individualGuestLastName",
            "individualGuestPhone", "individualGuestEmail");

    @Override
    @Transactional(readOnly = true)
    public ReportSummaryDto getReportSummary(ReportFilter filter) {
        return buildSummary(filter, loadRecords(filter));
    }

    private ReportSummaryDto buildSummary(ReportFilter filter, ReportRecords records) {
        List<Visit> visits = records.visits();

        long totalVisitors = visits.stream().mapToInt(Visit::getVisitorCount).sum();
        if (totalVisitors == 0 && !visits.isEmpty()) {
            totalVisitors = visits.size();
        }

        BigDecimal totalOpportunity = visits.stream()
                .map(v -> v.getOpportunityValue() != null ? v.getOpportunityValue() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        // Counted on the displayed status so these totals agree with the table and the status filter
        Map<VisitStatus, Long> statusCounts = visits.stream()
                .collect(Collectors.groupingBy(v -> effectiveStatus(v, records.booking(v)),
                        () -> new EnumMap<>(VisitStatus.class), Collectors.counting()));
        long activeCount = statusCounts.getOrDefault(VisitStatus.IN_PROGRESS, 0L);
        long completedCount = statusCounts.getOrDefault(VisitStatus.COMPLETED, 0L);
        List<ReportSummaryDto.StatusCountDto> statusDist = statusCounts.entrySet().stream()
                .map(e -> new ReportSummaryDto.StatusCountDto(e.getKey().name(), e.getValue(),
                        String.format("%.0f%%", e.getValue() * 100.0 / visits.size())))
                .sorted(Comparator.comparingLong(ReportSummaryDto.StatusCountDto::getCount).reversed())
                .toList();

        // Average over visits that took or will take place and have known times
        OptionalDouble avgDuration = visits.stream()
                .filter(v -> v.getStatus() != VisitStatus.CANCELLED && v.getStatus() != VisitStatus.REJECTED)
                .map(this::knownDurationMinutes)
                .filter(Objects::nonNull)
                .mapToLong(Long::longValue)
                .average();
        Long avgDurationMinutes = avgDuration.isPresent() ? Math.round(avgDuration.getAsDouble()) : null;

        DoubleSummaryStatistics ratings = visits.stream()
                .map(v -> averageRating(records.feedback(v)))
                .filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue)
                .summaryStatistics();

        // Find top department
        Map<String, Long> deptCounts = visits.stream()
                .filter(v -> v.getRequestingDepartment() != null && !v.getRequestingDepartment().isBlank())
                .collect(Collectors.groupingBy(v -> v.getRequestingDepartment().trim(), ReportServiceImpl::caseInsensitiveMap, Collectors.counting()));

        String topDept = "None";
        long topDeptCount = 0;
        if (!deptCounts.isEmpty()) {
            Map.Entry<String, Long> topEntry = Collections.max(deptCounts.entrySet(), Map.Entry.comparingByValue());
            topDept = topEntry.getKey();
            topDeptCount = topEntry.getValue();
        }

        // Find top meeting room
        Map<String, Long> roomCounts = visits.stream()
                .filter(v -> v.getLocationRoom() != null && !v.getLocationRoom().isBlank())
                .collect(Collectors.groupingBy(v -> v.getLocationRoom().trim(), ReportServiceImpl::caseInsensitiveMap, Collectors.counting()));

        String topRoom = "None";
        long topRoomCount = 0;
        if (!roomCounts.isEmpty()) {
            Map.Entry<String, Long> topRoomEntry = Collections.max(roomCounts.entrySet(), Map.Entry.comparingByValue());
            topRoom = topRoomEntry.getKey();
            topRoomCount = topRoomEntry.getValue();
        }

        // 1. Dynamic Meeting Room Distribution (Most Visited Rooms)
        List<ReportSummaryDto.DepartmentActivityDto> roomDist = new ArrayList<>();
        long grandTotalVisits = visits.size();
        for (Map.Entry<String, Long> entry : roomCounts.entrySet()) {
            double pctVal = grandTotalVisits > 0 ? (entry.getValue() / (double) grandTotalVisits) * 100.0 : 0.0;
            roomDist.add(ReportSummaryDto.DepartmentActivityDto.builder()
                    .name(entry.getKey())
                    .count(entry.getValue())
                    .pct(String.format("%.0f%%", pctVal))
                    .floor("Meeting Facility")
                    .build());
        }
        roomDist.sort((a, b) -> Long.compare(b.getCount(), a.getCount()));

        // 1b. Dynamic Department Distribution
        List<ReportSummaryDto.DepartmentActivityDto> deptDist = new ArrayList<>();
        for (Map.Entry<String, Long> entry : deptCounts.entrySet()) {
            double pctVal = grandTotalVisits > 0 ? (entry.getValue() / (double) grandTotalVisits) * 100.0 : 0.0;
            deptDist.add(ReportSummaryDto.DepartmentActivityDto.builder()
                    .name(entry.getKey())
                    .count(entry.getValue())
                    .pct(String.format("%.0f%%", pctVal))
                    .floor("HQ Division")
                    .build());
        }
        deptDist.sort((a, b) -> Long.compare(b.getCount(), a.getCount()));

        // 2. Dynamic Room Average Dwell Duration
        Map<String, List<Long>> roomDurations = caseInsensitiveMap();
        for (Visit v : visits) {
            String rName = (v.getLocationRoom() != null && !v.getLocationRoom().isBlank())
                    ? v.getLocationRoom().trim() : "Main Reception";
            long durationMinutes = 30;
            if (v.getActualCheckInTime() != null && v.getActualCheckOutTime() != null) {
                durationMinutes = Math.max(5, Duration.between(v.getActualCheckInTime(), v.getActualCheckOutTime()).toMinutes());
            } else if (v.getScheduledStartTime() != null && v.getScheduledEndTime() != null) {
                durationMinutes = Math.max(5, Duration.between(v.getScheduledStartTime(), v.getScheduledEndTime()).toMinutes());
            }
            roomDurations.computeIfAbsent(rName, k -> new ArrayList<>()).add(durationMinutes);
        }

        List<ReportSummaryDto.DepartmentDwellDto> roomDwellStats = new ArrayList<>();
        for (Map.Entry<String, List<Long>> entry : roomDurations.entrySet()) {
            double avgMin = entry.getValue().stream().mapToLong(Long::longValue).average().orElse(30.0);
            long avgMinRounded = Math.round(avgMin);
            String formatted = avgMinRounded >= 60
                    ? String.format("%dh %dm", avgMinRounded / 60, avgMinRounded % 60)
                    : String.format("%d mins", avgMinRounded);

            roomDwellStats.add(ReportSummaryDto.DepartmentDwellDto.builder()
                    .name(entry.getKey())
                    .avgMinutes(avgMinRounded)
                    .formattedDuration(formatted)
                    .subtitle("Average dwell (" + entry.getValue().size() + " visits)")
                    .build());
        }
        roomDwellStats.sort((a, b) -> Long.compare(b.getAvgMinutes(), a.getAvgMinutes()));

        // 2b. Dynamic Department Average Dwell Duration
        Map<String, List<Long>> deptDurations = caseInsensitiveMap();
        for (Visit v : visits) {
            String dName = v.getRequestingDepartment() != null ? v.getRequestingDepartment().trim() : "General Reception";
            long durationMinutes = 30;
            if (v.getActualCheckInTime() != null && v.getActualCheckOutTime() != null) {
                durationMinutes = Math.max(5, Duration.between(v.getActualCheckInTime(), v.getActualCheckOutTime()).toMinutes());
            } else if (v.getScheduledStartTime() != null && v.getScheduledEndTime() != null) {
                durationMinutes = Math.max(5, Duration.between(v.getScheduledStartTime(), v.getScheduledEndTime()).toMinutes());
            }
            deptDurations.computeIfAbsent(dName, k -> new ArrayList<>()).add(durationMinutes);
        }

        List<ReportSummaryDto.DepartmentDwellDto> dwellStats = new ArrayList<>();
        for (Map.Entry<String, List<Long>> entry : deptDurations.entrySet()) {
            double avgMin = entry.getValue().stream().mapToLong(Long::longValue).average().orElse(30.0);
            long avgMinRounded = Math.round(avgMin);
            String formatted = avgMinRounded >= 60
                    ? String.format("%dh %dm", avgMinRounded / 60, avgMinRounded % 60)
                    : String.format("%d mins", avgMinRounded);

            dwellStats.add(ReportSummaryDto.DepartmentDwellDto.builder()
                    .name(entry.getKey())
                    .avgMinutes(avgMinRounded)
                    .formattedDuration(formatted)
                    .subtitle("Average duration (" + entry.getValue().size() + " visits)")
                    .build());
        }

        // 3. Financial Deals
        List<Visit> dealsWithOpp = visits.stream()
                .filter(v -> v.getOpportunityValue() != null && v.getOpportunityValue().compareTo(BigDecimal.ZERO) > 0)
                .toList();

        long dealsCount = dealsWithOpp.size();
        BigDecimal avgDeal = BigDecimal.ZERO;
        if (dealsCount > 0) {
            avgDeal = totalOpportunity.divide(BigDecimal.valueOf(dealsCount), 2, java.math.RoundingMode.HALF_UP);
        }

        long internalCount = visits.stream()
                .filter(v -> v.getVisitType() == VisitType.INTERNAL)
                .count();
        long externalCount = visits.stream()
                .filter(v -> v.getVisitType() == VisitType.EXTERNAL
                        || v.getVisitType() == VisitType.VIP_DELEGATION)
                .count();
        long totalEngagements = internalCount + externalCount;
        double internalPct = totalEngagements > 0 ? (double) internalCount * 100.0 / totalEngagements : 0.0;
        double externalPct = totalEngagements > 0 ? (double) externalCount * 100.0 / totalEngagements : 0.0;

        double convRate = grandTotalVisits > 0 ? (completedCount / (double) grandTotalVisits) * 100.0 : 0.0;

        return ReportSummaryDto.builder()
                .totalVisits(visits.size())
                .totalVisitsUnfiltered(visitRepository.count())
                .appliedFilters(describeFilters(filter))
                .cancelledVisitsCount(statusCounts.getOrDefault(VisitStatus.CANCELLED, 0L))
                .statusDistribution(statusDist)
                .avgDurationMinutes(avgDurationMinutes)
                .avgDurationFormatted(avgDurationMinutes != null ? formatMinutes(avgDurationMinutes) : null)
                .averageRating(ratings.getCount() > 0 ? Math.round(ratings.getAverage() * 10.0) / 10.0 : null)
                .ratedVisitsCount(ratings.getCount())
                .totalVisitors(totalVisitors)
                .topDepartment(topDept)
                .topDepartmentVisitorsCount(topDeptCount)
                .topMeetingRoom(topRoom)
                .topMeetingRoomVisitorsCount(topRoomCount)
                .totalOpportunityUSD(totalOpportunity)
                .activeVisitorsCount(activeCount)
                .completedVisitorsCount(completedCount)
                .internalEngagementsCount(internalCount)
                .externalEngagementsCount(externalCount)
                .internalPercentage(Math.round(internalPct * 10.0) / 10.0)
                .externalPercentage(Math.round(externalPct * 10.0) / 10.0)
                .roomDistribution(roomDist)
                .roomDwellStats(roomDwellStats)
                .departmentDistribution(deptDist)
                .departmentDwellStats(dwellStats)
                .totalActivePipeline(totalOpportunity)
                .conversionRate(Math.round(convRate * 10.0) / 10.0)
                .avgDealSize(avgDeal)
                .totalDealsCount(dealsCount)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public ReportFilterOptionsDto getFilterOptions() {
        return new ReportFilterOptionsDto(
                distinctIgnoringCase(visitRepository.findDistinctDepartments()),
                distinctIgnoringCase(visitRepository.findDistinctRooms()));
    }

    /** Groups names the way the filters match them, so "Room A" and "room a" are one entry. */
    private static <V> Map<String, V> caseInsensitiveMap() {
        return new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    }

    private List<String> distinctIgnoringCase(List<String> values) {
        Set<String> sorted = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        sorted.addAll(values);
        return List.copyOf(sorted);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<VisitorReportItemDto> getDetailedReport(ReportFilter filter, int page, int size) {
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.max(1, size), LATEST_FIRST);
        Page<Visit> visitPage = visitRepository.findAll(buildFilterSpec(filter), pageable);
        ReportRecords records = withRelated(visitPage.getContent());

        return PageResponse.from(visitPage.map(v -> mapToReportItem(v, records)));
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportCsv(ReportFilter filter) {
        return exportRenderer.toCsv(loadExport(filter));
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportExcel(ReportFilter filter) {
        return exportRenderer.toExcel(loadExport(filter));
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportPdf(ReportFilter filter) {
        return exportRenderer.toPdf(loadExport(filter));
    }

    private ReportExportRenderer.ReportExport loadExport(ReportFilter filter) {
        ReportRecords records = loadRecords(filter);
        return new ReportExportRenderer.ReportExport(
                buildSummary(filter, records),
                records.visits().stream().map(v -> mapToReportItem(v, records)).toList());
    }

    /** Visits together with their linked bookings and feedback, keyed by visit id. */
    private record ReportRecords(List<Visit> visits, Map<UUID, RoomBooking> bookings, Map<UUID, VisitFeedback> feedbacks) {
        RoomBooking booking(Visit visit) {
            return bookings.get(visit.getId());
        }

        VisitFeedback feedback(Visit visit) {
            return feedbacks.get(visit.getId());
        }
    }

    private ReportRecords loadRecords(ReportFilter filter) {
        return withRelated(visitRepository.findAll(buildFilterSpec(filter), LATEST_FIRST));
    }

    private ReportRecords withRelated(List<Visit> visits) {
        Map<UUID, RoomBooking> bookings = new HashMap<>();
        Map<UUID, VisitFeedback> feedbacks = new HashMap<>();
        List<UUID> ids = visits.stream().map(Visit::getId).toList();
        for (int from = 0; from < ids.size(); from += LOOKUP_BATCH_SIZE) {
            List<UUID> batch = ids.subList(from, Math.min(ids.size(), from + LOOKUP_BATCH_SIZE));
            roomBookingRepository.findByLinkedVisitIdIn(batch).forEach(b -> bookings.put(b.getLinkedVisitId(), b));
            feedbackRepository.findByVisitIdIn(batch).forEach(f -> feedbacks.put(f.getVisit().getId(), f));
        }
        return new ReportRecords(visits, bookings, feedbacks);
    }

    /**
     * Status as shown in reports: a visit whose time has passed counts as completed even if nobody
     * closed it. Keep in step with {@link #statusPredicate}, which applies the same rule in SQL.
     */
    private VisitStatus effectiveStatus(Visit visit, RoomBooking booking) {
        boolean ended = visit.getScheduledEndTime() != null
                && visit.getScheduledEndTime().isBefore(Instant.now())
                && !NEVER_AUTO_COMPLETED.contains(visit.getStatus());
        if (visit.getActualCheckOutTime() != null
                || (booking != null && booking.getStatus() == RoomBookingStatus.COMPLETED)
                || ended) {
            return VisitStatus.COMPLETED;
        }
        return visit.getStatus() != null ? visit.getStatus() : VisitStatus.SUBMITTED;
    }

    private Long knownDurationMinutes(Visit v) {
        if (v.getActualCheckInTime() != null && v.getActualCheckOutTime() != null) {
            return Math.max(1, Duration.between(v.getActualCheckInTime(), v.getActualCheckOutTime()).toMinutes());
        }
        if (v.getScheduledStartTime() != null && v.getScheduledEndTime() != null) {
            return Math.max(1, Duration.between(v.getScheduledStartTime(), v.getScheduledEndTime()).toMinutes());
        }
        return null;
    }

    private String formatMinutes(long mins) {
        return mins < 60 ? mins + "m" : (mins / 60) + "h " + (mins % 60) + "m";
    }

    private Double averageRating(VisitFeedback feedback) {
        if (feedback == null || !feedback.isSubmitted()) {
            return null;
        }
        OptionalDouble avg = Stream.of(feedback.getHospitalityRating(), feedback.getFacilityRating(), feedback.getObjectiveRating())
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .average();
        return avg.isPresent() ? avg.getAsDouble() : null;
    }

    private VisitorReportItemDto mapToReportItem(Visit visit, ReportRecords records) {
        String name = visit.getGuestDisplayName();
        String phone = visit.getVisitorPhone() != null ? visit.getVisitorPhone() : visit.getIndividualGuestPhone();
        String email = visit.getVisitorEmail() != null ? visit.getVisitorEmail() : visit.getIndividualGuestEmail();

        String host = "";
        String hostPhone = "";
        String hostEmail = "";
        String meetingTitle = visit.getTitle() != null && !visit.getTitle().isBlank() ? visit.getTitle().trim() : "Executive Session";
        String purpose = visit.getVisitObjective() != null && !visit.getVisitObjective().isBlank() ? visit.getVisitObjective().trim() : "";
        String requestedItems = "";
        String cancellationReason = visit.getDecisionNotes();
        String cancelledBy = null;

        RoomBooking rb = records.booking(visit);
        if (rb != null) {
            if (rb.getBookedByName() != null && !rb.getBookedByName().isBlank()) {
                host = rb.getBookedByName().trim();
            } else if (rb.getBookedByEmail() != null && !rb.getBookedByEmail().isBlank()) {
                host = rb.getBookedByEmail().trim();
            }
            if (rb.getBookedByPhone() != null && !rb.getBookedByPhone().isBlank()) {
                hostPhone = rb.getBookedByPhone().trim();
            }
            if (rb.getBookedByEmail() != null && !rb.getBookedByEmail().isBlank()) {
                hostEmail = rb.getBookedByEmail().trim();
            }
            if (rb.getMeetingTitle() != null && !rb.getMeetingTitle().isBlank()) {
                meetingTitle = rb.getMeetingTitle().trim();
            }
            if (rb.getMeetingAgenda() != null && !rb.getMeetingAgenda().isBlank()) {
                purpose = rb.getMeetingAgenda().trim();
            }
            if (rb.getRequestedItems() != null && !rb.getRequestedItems().isBlank()) {
                requestedItems = rb.getRequestedItems().trim();
            }
            if (cancellationReason == null && rb.getCancellationReason() != null) {
                cancellationReason = rb.getCancellationReason();
            }
            if (cancelledBy == null && rb.getCancelledByName() != null) {
                cancelledBy = rb.getCancelledByName();
            }
        } else if (visit.getSponsor() != null) {
            if (visit.getSponsor().getFullName() != null && !visit.getSponsor().getFullName().isBlank()) {
                host = visit.getSponsor().getFullName().trim();
            }
            if (visit.getSponsor().getPhoneNumber() != null) {
                hostPhone = visit.getSponsor().getPhoneNumber().trim();
            }
            if (visit.getSponsor().getEmail() != null) {
                hostEmail = visit.getSponsor().getEmail().trim();
            }
        }

        String guestOrg = "";
        if (visit.getGuestOrganization() != null && visit.getGuestOrganization().getName() != null) {
            guestOrg = visit.getGuestOrganization().getName().trim();
        }

        String roomLocation = (visit.getLocationRoom() != null && !visit.getLocationRoom().isBlank())
                ? visit.getLocationRoom().trim()
                : "—";

        String status = effectiveStatus(visit, rb).name();

        String duration = "—";
        if (visit.getActualCheckInTime() != null) {
            Instant end = visit.getActualCheckOutTime() != null ? visit.getActualCheckOutTime() : Instant.now();
            long mins = Math.max(1, Duration.between(visit.getActualCheckInTime(), end).toMinutes());
            duration = formatMinutes(mins);
        } else if (visit.getScheduledStartTime() != null && visit.getScheduledEndTime() != null) {
            long mins = Math.max(1, Duration.between(visit.getScheduledStartTime(), visit.getScheduledEndTime()).toMinutes());
            duration = formatMinutes(mins);
        }

        String feedback = "Pending Feedback";
        if ("IN_PROGRESS".equalsIgnoreCase(status)) {
            feedback = "In Progress";
        } else if ("CANCELLED".equalsIgnoreCase(status)) {
            feedback = "Cancelled";
        } else if ("SCHEDULED".equalsIgnoreCase(status) || "APPROVED".equalsIgnoreCase(status)) {
            feedback = "Scheduled";
        } else if ("COMPLETED".equalsIgnoreCase(status)) {
            feedback = "Not Rated";
        }

        Double rating = averageRating(records.feedback(visit));
        if (rating != null) {
            feedback = String.format(Locale.US, "%.1f ★", rating);
        }

        return VisitorReportItemDto.builder()
                .id(visit.getId())
                .visitCode(visit.getVisitCode())
                .name(name != null ? name : "Visitor")
                .phone(phone != null ? phone : "—")
                .email(email != null ? email : "—")
                .guestOrganization(guestOrg)
                .meetingTitle(meetingTitle)
                .purpose(purpose)
                .department(visit.getRequestingDepartment())
                .floor(roomLocation)
                .meetingWith(host)
                .hostPhone(hostPhone)
                .hostEmail(hostEmail)
                .requestedItems(requestedItems)
                .scheduledStartTime(visit.getScheduledStartTime())
                .scheduledEndTime(visit.getScheduledEndTime())
                .checkInTime(visit.getActualCheckInTime())
                .checkOutTime(visit.getActualCheckOutTime())
                .visitorCount(visit.getVisitorCount())
                .duration(duration)
                .feedback(feedback)
                .status(status)
                .cancellationReason(cancellationReason)
                .cancelledBy(cancelledBy)
                .engagementType(visit.getVisitType() != null ? visit.getVisitType().name() : (rb != null && rb.getEngagementType() != null ? rb.getEngagementType().name() : "INTERNAL"))
                .opportunityValue(visit.getOpportunityValue())
                .createdAt(visit.getCreatedAt())
                .build();
    }

    private Specification<Visit> buildFilterSpec(ReportFilter filter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            Expression<Instant> date = filter.getDateBasis() == ReportFilter.DateBasis.CREATED
                    ? root.get("createdAt")
                    : cb.<Instant>coalesce()
                            .value(root.<Instant>get("scheduledStartTime"))
                            .value(root.<Instant>get("actualCheckInTime"))
                            .value(root.<Instant>get("createdAt"));
            if (filter.getStartDate() != null) {
                predicates.add(cb.greaterThanOrEqualTo(date, filter.getStartDate()));
            }
            if (filter.getEndDate() != null) {
                predicates.add(cb.lessThanOrEqualTo(date, filter.getEndDate()));
            }
            if (isSelected(filter.getDepartment())) {
                predicates.add(equalsIgnoringCase(cb, root.get("requestingDepartment"), filter.getDepartment()));
            }
            if (isSelected(filter.getRoom())) {
                predicates.add(equalsIgnoringCase(cb, root.get("locationRoom"), filter.getRoom()));
            }
            if ("INTERNAL".equalsIgnoreCase(filter.getEngagementType())) {
                predicates.add(cb.equal(root.get("visitType"), VisitType.INTERNAL));
            } else if ("EXTERNAL".equalsIgnoreCase(filter.getEngagementType())) {
                predicates.add(root.get("visitType").in(VisitType.EXTERNAL, VisitType.VIP_DELEGATION));
            }
            if (filter.getStatus() != null) {
                predicates.add(statusPredicate(filter.getStatus(), root, query, cb));
            }
            if (filter.getSearch() != null && !filter.getSearch().isBlank()) {
                Join<Visit, Organization> org = root.join("guestOrganization", JoinType.LEFT);
                Join<Visit, User> sponsor = root.join("sponsor", JoinType.LEFT);
                // Every word must match somewhere, so full names match across separate name columns
                for (String word : filter.getSearch().trim().split("\\s+")) {
                    predicates.add(searchPredicate(word, root, org, sponsor, query, cb));
                }
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private boolean isSelected(String value) {
        return value != null && !value.isBlank()
                && !"ALL".equalsIgnoreCase(value.trim()) && !"All Departments".equalsIgnoreCase(value.trim());
    }

    private Predicate equalsIgnoringCase(CriteriaBuilder cb, Expression<String> field, String value) {
        return cb.equal(cb.lower(cb.trim(field)), value.trim().toLowerCase(Locale.ROOT));
    }

    /** SQL counterpart of {@link #effectiveStatus}. */
    private Predicate statusPredicate(VisitStatus status, Root<Visit> root, CriteriaQuery<?> query, CriteriaBuilder cb) {
        Subquery<Integer> completedBooking = query.subquery(Integer.class);
        Root<RoomBooking> booking = completedBooking.from(RoomBooking.class);
        completedBooking.select(cb.literal(1)).where(
                cb.equal(booking.get("linkedVisitId"), root.get("id")),
                cb.equal(booking.get("status"), RoomBookingStatus.COMPLETED));

        Predicate completed = cb.or(
                root.get("actualCheckOutTime").isNotNull(),
                cb.exists(completedBooking),
                cb.and(root.get("scheduledEndTime").isNotNull(),
                        cb.lessThan(root.<Instant>get("scheduledEndTime"), Instant.now()),
                        cb.not(root.get("status").in(NEVER_AUTO_COMPLETED))));

        Predicate stored = cb.equal(root.get("status"), status);
        return status == VisitStatus.COMPLETED
                ? cb.or(stored, completed)
                : cb.and(stored, cb.not(completed));
    }

    private Predicate searchPredicate(String word, Root<Visit> root, Join<Visit, Organization> org, Join<Visit, User> sponsor,
                                      CriteriaQuery<?> query, CriteriaBuilder cb) {
        String escaped = word.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String pattern = "%" + escaped + "%";

        List<Predicate> matches = new ArrayList<>();
        for (String field : SEARCHED_VISIT_FIELDS) {
            matches.add(cb.like(cb.lower(root.get(field)), pattern, '\\'));
        }
        matches.add(cb.like(cb.lower(org.get("name")), pattern, '\\'));
        matches.add(cb.like(cb.lower(sponsor.get("firstName")), pattern, '\\'));
        matches.add(cb.like(cb.lower(sponsor.get("middleName")), pattern, '\\'));
        matches.add(cb.like(cb.lower(sponsor.get("lastName")), pattern, '\\'));

        Subquery<Integer> bookingMatch = query.subquery(Integer.class);
        Root<RoomBooking> booking = bookingMatch.from(RoomBooking.class);
        bookingMatch.select(cb.literal(1)).where(
                cb.equal(booking.get("linkedVisitId"), root.get("id")),
                cb.or(cb.like(cb.lower(booking.get("meetingTitle")), pattern, '\\'),
                        cb.like(cb.lower(booking.get("meetingAgenda")), pattern, '\\'),
                        cb.like(cb.lower(booking.get("bookedByName")), pattern, '\\')));
        matches.add(cb.exists(bookingMatch));
        return cb.or(matches.toArray(new Predicate[0]));
    }

    /** Human-readable list of the filters in effect; empty when the report covers all records. */
    private List<ReportSummaryDto.AppliedFilterDto> describeFilters(ReportFilter filter) {
        List<ReportSummaryDto.AppliedFilterDto> applied = new ArrayList<>();
        if (filter.getStartDate() != null || filter.getEndDate() != null) {
            String label = filter.getDateBasis() == ReportFilter.DateBasis.CREATED ? "Created Date" : "Visit Date";
            String from = filter.getStartDate() != null ? ReportExportRenderer.DATE_FORMATTER.format(filter.getStartDate()) : null;
            String to = filter.getEndDate() != null ? ReportExportRenderer.DATE_FORMATTER.format(filter.getEndDate()) : null;
            String value = from == null ? "Up to " + to : to == null ? "From " + from : from.equals(to) ? from : from + " to " + to;
            applied.add(new ReportSummaryDto.AppliedFilterDto(label, value));
        }
        if (isSelected(filter.getDepartment())) {
            applied.add(new ReportSummaryDto.AppliedFilterDto("Department", filter.getDepartment().trim()));
        }
        if (isSelected(filter.getRoom())) {
            applied.add(new ReportSummaryDto.AppliedFilterDto("Room", filter.getRoom().trim()));
        }
        if ("INTERNAL".equalsIgnoreCase(filter.getEngagementType()) || "EXTERNAL".equalsIgnoreCase(filter.getEngagementType())) {
            applied.add(new ReportSummaryDto.AppliedFilterDto("Engagement", ReportExportRenderer.engagementLabel(filter.getEngagementType())));
        }
        if (filter.getStatus() != null) {
            applied.add(new ReportSummaryDto.AppliedFilterDto("Status", ReportExportRenderer.statusLabel(filter.getStatus().name())));
        }
        if (filter.getSearch() != null && !filter.getSearch().isBlank()) {
            applied.add(new ReportSummaryDto.AppliedFilterDto("Search", filter.getSearch().trim()));
        }
        return applied;
    }
}
