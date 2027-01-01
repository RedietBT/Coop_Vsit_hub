package com.example.coop_vsit_hub.report_management.service;

import com.example.coop_vsit_hub.report_management.dto.ReportSummaryDto;
import com.example.coop_vsit_hub.report_management.dto.VisitorReportItemDto;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.FontFactory;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Renders a filtered report as CSV, Excel (SpreadsheetML) or PDF. Every format states the filters
 * in effect, the matching record count directly above the table columns, and the summary measures.
 */
@Component
@Slf4j
public class ReportExportRenderer {

    public record ReportExport(ReportSummaryDto summary, List<VisitorReportItemDto> items) {
    }

    private record Column(String header, int width, Function<VisitorReportItemDto, Object> value) {
    }

    private record Entry(String label, Object value) {
    }

    private record Section(String title, List<Entry> entries) {
    }

    private static final ZoneId REPORT_ZONE = ZoneId.of("Africa/Addis_Ababa");
    static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).withZone(REPORT_ZONE);
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("M/d/yyyy, h:mm:ss a", Locale.US).withZone(REPORT_ZONE);

    private static final String REPORT_TITLE = "Cooperative Bank of Oromia - Visitor Report & Analytics";
    private static final Color BRAND = new Color(0, 173, 239);

    private static final List<Column> COLUMNS = List.of(
            new Column("Visit / Booking Code", 120, VisitorReportItemDto::getVisitCode),
            new Column("Meeting Name / Title", 180, VisitorReportItemDto::getMeetingTitle),
            new Column("Reason / Purpose / Agenda", 220, VisitorReportItemDto::getPurpose),
            new Column("Engagement Type", 150, i -> engagementLabel(i.getEngagementType())),
            new Column("Visitor / Guest Name", 160, VisitorReportItemDto::getName),
            new Column("Visitor Phone", 120, VisitorReportItemDto::getPhone),
            new Column("Visitor Email", 160, VisitorReportItemDto::getEmail),
            new Column("Guest Organization", 160, VisitorReportItemDto::getGuestOrganization),
            new Column("Visitor Count / Attendees", 90, i -> i.getVisitorCount() != null ? i.getVisitorCount() : 1),
            new Column("Meeting Room / Facility", 150, VisitorReportItemDto::getFloor),
            new Column("Managing Department", 150, VisitorReportItemDto::getDepartment),
            new Column("Host / Reserving Staff", 150, VisitorReportItemDto::getMeetingWith),
            new Column("Host Phone", 120, VisitorReportItemDto::getHostPhone),
            new Column("Host Email", 160, VisitorReportItemDto::getHostEmail),
            new Column("Requested Amenities & Refreshments", 180, VisitorReportItemDto::getRequestedItems),
            new Column("Scheduled Start Time", 140, i -> formatDateTime(i.getScheduledStartTime())),
            new Column("Scheduled End Time", 140, i -> formatDateTime(i.getScheduledEndTime())),
            new Column("Actual Check-In Time", 140, i -> formatDateTime(i.getCheckInTime())),
            new Column("Actual Check-Out Time", 140, i -> formatDateTime(i.getCheckOutTime())),
            new Column("Duration", 90, VisitorReportItemDto::getDuration),
            new Column("Status", 100, VisitorReportItemDto::getStatus),
            new Column("Cancellation Reason", 180, VisitorReportItemDto::getCancellationReason),
            new Column("Cancelled By", 120, VisitorReportItemDto::getCancelledBy),
            new Column("Visitor Feedback / Rating", 90, VisitorReportItemDto::getFeedback),
            new Column("Pipeline Opportunity ($ USD)", 100, i -> i.getOpportunityValue() != null ? i.getOpportunityValue() : BigDecimal.ZERO),
            new Column("Created Date", 140, i -> formatDateTime(i.getCreatedAt())));

    static String engagementLabel(String engagementType) {
        return "INTERNAL".equalsIgnoreCase(engagementType) ? "Internal (Staff Only)" : "External (Stakeholders)";
    }

    static String statusLabel(String status) {
        String words = status.replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    private static String formatDateTime(Instant instant) {
        return instant == null ? "—" : DATE_TIME_FORMATTER.format(instant);
    }

    // ---------------------------------------------------------------- shared content

    private String recordCountText(ReportSummaryDto s) {
        return s.getAppliedFilters().isEmpty()
                ? "Total records: " + s.getTotalVisits() + " (no filters applied)"
                : "Records under this filter: " + s.getTotalVisits() + " of " + s.getTotalVisitsUnfiltered();
    }

    private String filterText(ReportSummaryDto s) {
        return s.getAppliedFilters().stream()
                .map(f -> f.getLabel() + ": " + f.getValue())
                .collect(Collectors.joining(" | "));
    }

    private String tableCaption(ReportSummaryDto s) {
        return s.getAppliedFilters().isEmpty() ? recordCountText(s) : recordCountText(s) + "  |  " + filterText(s);
    }

    private List<Entry> filterEntries(ReportSummaryDto s) {
        if (s.getAppliedFilters().isEmpty()) {
            return List.of(new Entry("Filters", "None - all records"));
        }
        return s.getAppliedFilters().stream().map(f -> new Entry(f.getLabel(), (Object) f.getValue())).toList();
    }

    private List<Entry> measures(ReportSummaryDto s) {
        List<Entry> m = new ArrayList<>();
        m.add(new Entry("Records (Visits)", s.getTotalVisits()));
        m.add(new Entry("Total Visitors", s.getTotalVisitors()));
        m.add(new Entry("Completed", s.getCompletedVisitorsCount()));
        m.add(new Entry("In Progress", s.getActiveVisitorsCount()));
        m.add(new Entry("Cancelled", s.getCancelledVisitsCount()));
        m.add(new Entry("Completion Rate", s.getConversionRate() + "%"));
        m.add(new Entry("Internal Engagements", s.getInternalEngagementsCount()));
        m.add(new Entry("External Engagements", s.getExternalEngagementsCount()));
        m.add(new Entry("Average Duration", s.getAvgDurationFormatted() != null ? s.getAvgDurationFormatted() : "—"));
        m.add(new Entry("Average Rating", s.getAverageRating() != null
                ? s.getAverageRating() + " / 5 (" + s.getRatedVisitsCount() + " rated)" : "—"));
        m.add(new Entry("Top Department", s.getTopDepartment()));
        m.add(new Entry("Pipeline Opportunity ($ USD)", s.getTotalOpportunityUSD()));
        return m;
    }

    private List<Section> breakdowns(ReportSummaryDto s) {
        return List.of(
                new Section("Records by Status", s.getStatusDistribution().stream()
                        .map(c -> new Entry(statusLabel(c.getStatus()), (Object) c.getCount())).toList()),
                new Section("Records by Department", activityEntries(s.getDepartmentDistribution())),
                new Section("Records by Room", activityEntries(s.getRoomDistribution())));
    }

    private List<Entry> activityEntries(List<ReportSummaryDto.DepartmentActivityDto> activity) {
        return activity.stream().map(d -> new Entry(d.getName(), (Object) d.getCount())).toList();
    }

    // ---------------------------------------------------------------- CSV

    public byte[] toCsv(ReportExport export) {
        ReportSummaryDto summary = export.summary();
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // BOM so Excel opens the file as UTF-8

        csvRow(sb, List.of(REPORT_TITLE));
        csvRow(sb, List.of("Exported On", formatDateTime(Instant.now())));
        sb.append('\n');
        csvSection(sb, new Section("Applied Filters", filterEntries(summary)));
        csvSection(sb, new Section("Summary Measures", measures(summary)));
        breakdowns(summary).forEach(section -> csvSection(sb, section));

        csvRow(sb, List.of(tableCaption(summary)));
        csvRow(sb, COLUMNS.stream().map(Column::header).toList());
        for (VisitorReportItemDto item : export.items()) {
            csvRow(sb, COLUMNS.stream().map(c -> c.value().apply(item)).toList());
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void csvSection(StringBuilder sb, Section section) {
        csvRow(sb, List.of(section.title()));
        section.entries().forEach(e -> csvRow(sb, List.of(e.label(), e.value())));
        sb.append('\n');
    }

    private void csvRow(StringBuilder sb, List<?> values) {
        sb.append(values.stream().map(this::csvValue).collect(Collectors.joining(","))).append('\n');
    }

    private String csvValue(Object value) {
        if (value == null) return "";
        if (value instanceof Number) return value.toString();
        String text = value.toString();
        // Visitor-supplied text must not run as a formula; "+251..." phone numbers are left alone
        if (text.matches("(?s)[=@\\t\\r].*|[+-][^0-9].*")) {
            text = "'" + text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    // ---------------------------------------------------------------- Excel

    public byte[] toExcel(ReportExport export) {
        ReportSummaryDto summary = export.summary();
        StringBuilder sb = new StringBuilder();
        sb.append("""
                <?xml version="1.0" encoding="UTF-8"?>
                <?mso-application progid="Excel.Sheet"?>
                <Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
                 xmlns:x="urn:schemas-microsoft-com:office:excel"
                 xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
                 <Styles>
                  <Style ss:ID="Default" ss:Name="Normal"><Alignment ss:Vertical="Center"/><Font ss:FontName="Calibri" ss:Size="11" ss:Color="#1F2937"/></Style>
                  <Style ss:ID="TitleStyle"><Font ss:FontName="Calibri" ss:Size="16" ss:Color="#00ADEF" ss:Bold="1"/></Style>
                  <Style ss:ID="LabelStyle"><Alignment ss:Horizontal="Left"/><Font ss:FontName="Calibri" ss:Size="11" ss:Color="#1F2937" ss:Bold="1"/></Style>
                  <Style ss:ID="ValueStyle"><Alignment ss:Horizontal="Left"/></Style>
                  <Style ss:ID="CaptionStyle"><Alignment ss:Vertical="Center"/><Font ss:FontName="Calibri" ss:Size="12" ss:Color="#0F172A" ss:Bold="1"/><Interior ss:Color="#E0F4FD" ss:Pattern="Solid"/></Style>
                """);
        sb.append(borderedStyle("HeaderStyle", "#0072BC",
                "<Alignment ss:Horizontal=\"Center\" ss:Vertical=\"Center\" ss:WrapText=\"1\"/>",
                "<Font ss:FontName=\"Calibri\" ss:Size=\"11\" ss:Color=\"#FFFFFF\" ss:Bold=\"1\"/><Interior ss:Color=\"#00ADEF\" ss:Pattern=\"Solid\"/>"));
        sb.append(borderedStyle("DataStyle", "#E5E7EB", "<Alignment ss:Vertical=\"Center\"/>",
                "<Font ss:FontName=\"Calibri\" ss:Size=\"10\" ss:Color=\"#1F2937\"/>"));
        sb.append(borderedStyle("CodeStyle", "#E5E7EB", "<Alignment ss:Horizontal=\"Center\" ss:Vertical=\"Center\"/>",
                "<Font ss:FontName=\"Consolas\" ss:Size=\"10\" ss:Color=\"#00ADEF\" ss:Bold=\"1\"/>"));
        sb.append(" </Styles>\n");

        appendReportSheet(sb, export);
        appendSummarySheet(sb, summary);
        sb.append("</Workbook>\n");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private void appendReportSheet(StringBuilder sb, ReportExport export) {
        int headerRow = 2;
        int lastRow = headerRow + export.items().size();
        sb.append(" <Worksheet ss:Name=\"Visitor &amp; Room Report\">\n  <Table>\n");
        COLUMNS.forEach(c -> sb.append("   <Column ss:Width=\"").append(c.width()).append("\"/>\n"));

        sb.append("   <Row ss:Height=\"24\"><Cell ss:StyleID=\"CaptionStyle\" ss:MergeAcross=\"").append(COLUMNS.size() - 1)
          .append("\"><Data ss:Type=\"String\">").append(escapeXml(tableCaption(export.summary()))).append("</Data></Cell></Row>\n");
        sb.append("   <Row ss:Height=\"28\">\n");
        COLUMNS.forEach(c -> xmlCell(sb, "HeaderStyle", c.header()));
        sb.append("   </Row>\n");
        for (VisitorReportItemDto item : export.items()) {
            sb.append("   <Row ss:Height=\"20\">\n");
            for (int i = 0; i < COLUMNS.size(); i++) {
                xmlCell(sb, i == 0 ? "CodeStyle" : "DataStyle", COLUMNS.get(i).value().apply(item));
            }
            sb.append("   </Row>\n");
        }
        sb.append("  </Table>\n");
        // Keep the count and column headers visible while scrolling
        sb.append("  <WorksheetOptions xmlns=\"urn:schemas-microsoft-com:office:excel\"><FreezePanes/><FrozenNoSplit/>")
          .append("<SplitHorizontal>2</SplitHorizontal><TopRowBottomPane>2</TopRowBottomPane><ActivePane>2</ActivePane></WorksheetOptions>\n");
        sb.append("  <AutoFilter x:Range=\"R").append(headerRow).append("C1:R").append(lastRow).append('C').append(COLUMNS.size())
          .append("\" xmlns=\"urn:schemas-microsoft-com:office:excel\"/>\n </Worksheet>\n");
    }

    private void appendSummarySheet(StringBuilder sb, ReportSummaryDto summary) {
        sb.append(" <Worksheet ss:Name=\"Filters &amp; Summary\">\n  <Table>\n   <Column ss:Width=\"220\"/>\n   <Column ss:Width=\"260\"/>\n");
        sb.append("   <Row ss:Height=\"26\">\n");
        xmlCell(sb, "TitleStyle", REPORT_TITLE);
        sb.append("   </Row>\n");
        xmlEntry(sb, new Entry("Exported On", formatDateTime(Instant.now())));

        List<Section> sections = new ArrayList<>();
        sections.add(new Section("Applied Filters", filterEntries(summary)));
        sections.add(new Section("Summary Measures", measures(summary)));
        sections.addAll(breakdowns(summary));
        for (Section section : sections) {
            sb.append("   <Row/>\n   <Row>\n");
            xmlCell(sb, "CaptionStyle", section.title());
            xmlCell(sb, "CaptionStyle", "");
            sb.append("   </Row>\n");
            section.entries().forEach(e -> xmlEntry(sb, e));
        }
        sb.append("  </Table>\n </Worksheet>\n");
    }

    private void xmlEntry(StringBuilder sb, Entry entry) {
        sb.append("   <Row>\n");
        xmlCell(sb, "LabelStyle", entry.label());
        xmlCell(sb, "ValueStyle", entry.value());
        sb.append("   </Row>\n");
    }

    private String borderedStyle(String id, String borderColor, String alignment, String fontAndFill) {
        String borders = List.of("Bottom", "Left", "Right", "Top").stream()
                .map(p -> "<Border ss:Position=\"" + p + "\" ss:LineStyle=\"Continuous\" ss:Weight=\"1\" ss:Color=\"" + borderColor + "\"/>")
                .collect(Collectors.joining());
        return "  <Style ss:ID=\"" + id + "\">" + alignment + "<Borders>" + borders + "</Borders>" + fontAndFill + "</Style>\n";
    }

    private void xmlCell(StringBuilder sb, String styleId, Object value) {
        String type = value instanceof Number ? "Number" : "String";
        sb.append("    <Cell ss:StyleID=\"").append(styleId).append("\"><Data ss:Type=\"").append(type).append("\">")
          .append(value != null ? escapeXml(value.toString()) : "").append("</Data></Cell>\n");
    }

    private String escapeXml(String val) {
        // Control characters are illegal in XML 1.0 and would make the workbook unreadable
        return val.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "")
                  .replace("&", "&amp;")
                  .replace("<", "&lt;")
                  .replace(">", "&gt;")
                  .replace("\"", "&quot;")
                  .replace("'", "&apos;");
    }

    // ---------------------------------------------------------------- PDF

    public byte[] toPdf(ReportExport export) {
        ReportSummaryDto summary = export.summary();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4.rotate(), 20, 20, 30, 30);
            PdfWriter writer = PdfWriter.getInstance(document, out);
            writer.setPageEvent(new PageNumberFooter());
            document.open();

            document.add(new Paragraph(REPORT_TITLE, font(true, 16, BRAND)));
            Paragraph sub = new Paragraph("Executive & Innovation Hub | Exported on " + formatDateTime(Instant.now()), font(false, 10, Color.GRAY));
            sub.setSpacingAfter(10);
            document.add(sub);

            Paragraph filters = new Paragraph();
            filters.add(new Chunk("Applied filters:  ", font(true, 10, Color.DARK_GRAY)));
            filters.add(new Chunk(summary.getAppliedFilters().isEmpty() ? "None - all records" : filterText(summary), font(false, 10, Color.DARK_GRAY)));
            filters.setSpacingAfter(10);
            document.add(filters);

            PdfPTable measureTable = new PdfPTable(6);
            measureTable.setWidthPercentage(100);
            measureTable.setSpacingAfter(10);
            measures(summary).forEach(m -> measureTable.addCell(measureCell(m)));
            document.add(measureTable);

            document.add(breakdownTable(breakdowns(summary)));
            document.add(detailTable(export));
            document.close();
            return out.toByteArray();
        } catch (Exception e) {
            log.error("Failed to generate PDF report: {}", e.getMessage(), e);
            throw new IllegalStateException("Failed to generate PDF report: " + e.getMessage());
        }
    }

    private PdfPTable detailTable(ReportExport export) {
        PdfPTable table = new PdfPTable(new float[]{1.5f, 2.4f, 2.6f, 1.7f, 1.7f, 1.9f, 1.0f, 1.3f, 1.2f});
        table.setWidthPercentage(100);

        PdfPCell caption = new PdfPCell(new Phrase(tableCaption(export.summary()), font(true, 10, new Color(15, 23, 42))));
        caption.setColspan(9);
        caption.setPadding(7);
        caption.setBackgroundColor(new Color(224, 244, 253));
        caption.setBorderColor(BRAND);
        table.addCell(caption);

        for (String header : List.of("Visit Code", "Visitor & Org", "Meeting Name / Purpose", "Room", "Host", "Scheduled / Check-In", "Duration", "Status", "Feedback")) {
            PdfPCell cell = new PdfPCell(new Phrase(header, font(true, 9, Color.WHITE)));
            cell.setBackgroundColor(BRAND);
            cell.setPadding(6);
            cell.setHorizontalAlignment(Element.ALIGN_CENTER);
            table.addCell(cell);
        }
        table.setHeaderRows(2); // repeat the count and column headers on every page

        Font rowFont = font(false, 8, Color.DARK_GRAY);
        for (VisitorReportItemDto item : export.items()) {
            table.addCell(createCell(item.getVisitCode(), rowFont));
            table.addCell(createCell(lines(item.getName(),
                    hasText(item.getGuestOrganization()) ? "(" + item.getGuestOrganization() + ")" : null,
                    "—".equals(item.getPhone()) ? null : item.getPhone()), rowFont));
            table.addCell(createCell(lines(item.getMeetingTitle(), item.getPurpose(),
                    hasText(item.getRequestedItems()) ? "Items: " + item.getRequestedItems() : null), rowFont));
            table.addCell(createCell(orDash(item.getFloor()), rowFont));
            table.addCell(createCell(orDash(item.getMeetingWith()), rowFont));
            table.addCell(createCell(lines(formatDateTime(item.getScheduledStartTime()),
                    item.getCheckInTime() != null ? "In: " + formatDateTime(item.getCheckInTime()) : null), rowFont));
            table.addCell(createCell(item.getDuration(), rowFont));
            table.addCell(createCell(statusLabel(item.getStatus()), rowFont));
            // The built-in PDF fonts have no star glyph
            table.addCell(createCell(item.getFeedback().replace(" ★", " / 5"), rowFont));
        }
        if (export.items().isEmpty()) {
            PdfPCell empty = createCell("No records match the applied filters.", rowFont);
            empty.setColspan(9);
            empty.setPadding(14);
            empty.setHorizontalAlignment(Element.ALIGN_CENTER);
            table.addCell(empty);
        }
        return table;
    }

    private PdfPTable breakdownTable(List<Section> sections) {
        PdfPTable table = new PdfPTable(sections.size());
        table.setWidthPercentage(100);
        table.setSpacingAfter(12);
        for (Section section : sections) {
            PdfPCell cell = new PdfPCell();
            cell.setPadding(8);
            cell.setBorderColor(new Color(220, 224, 230));
            cell.addElement(new Paragraph(section.title(), font(true, 9, BRAND)));
            if (section.entries().isEmpty()) {
                cell.addElement(new Paragraph("—", font(false, 8, Color.GRAY)));
            }
            for (Entry e : section.entries()) {
                cell.addElement(new Paragraph(11, e.label() + ": " + e.value(), font(false, 8, Color.DARK_GRAY)));
            }
            table.addCell(cell);
        }
        return table;
    }

    private PdfPCell measureCell(Entry measure) {
        Object value = measure.value() instanceof BigDecimal amount ? String.format(Locale.US, "%,.2f", amount) : measure.value();
        PdfPCell cell = new PdfPCell();
        cell.setBackgroundColor(new Color(245, 247, 250));
        cell.setPadding(7);
        cell.setBorderColor(new Color(220, 224, 230));
        cell.addElement(new Paragraph(10, measure.label(), font(false, 8, Color.GRAY)));
        cell.addElement(new Paragraph(13, String.valueOf(value), font(true, 11, new Color(15, 23, 42))));
        return cell;
    }

    private PdfPCell createCell(String text, Font font) {
        PdfPCell cell = new PdfPCell(new Phrase(text != null ? text : "", font));
        cell.setPadding(5);
        cell.setBorderColor(new Color(230, 233, 238));
        return cell;
    }

    private static Font font(boolean bold, float size, Color color) {
        return FontFactory.getFont(bold ? FontFactory.HELVETICA_BOLD : FontFactory.HELVETICA, size, color);
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static String orDash(String text) {
        return hasText(text) ? text : "—";
    }

    private static String lines(String... parts) {
        return java.util.Arrays.stream(parts).filter(ReportExportRenderer::hasText).collect(Collectors.joining("\n"));
    }

    private static class PageNumberFooter extends PdfPageEventHelper {
        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            Rectangle page = document.getPageSize();
            ColumnText.showTextAligned(writer.getDirectContent(), Element.ALIGN_RIGHT,
                    new Phrase("Page " + writer.getPageNumber(), font(false, 8, Color.GRAY)),
                    page.getRight() - document.rightMargin(), 15, 0);
        }
    }
}
