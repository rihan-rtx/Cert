package com.certgen.v2.service;

import com.certgen.v2.dto.BatchJobResponseDto;
import com.certgen.v2.security.TenantContextService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencsv.CSVReader;
import org.apache.poi.ss.usermodel.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class BulkIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BulkIngestionService.class);
    private static final long MAX_FILE_SIZE_BYTES = 20L * 1024 * 1024; // 20 MB ceiling
    private static final int MAX_ROWS_CEILING = 50_000;
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9+_.-]+@(.+)$");

    private final JdbcTemplate jdbcTemplate;
    private final TenantContextService tenantContextService;
    private final ObjectMapper objectMapper;
    private final WalletService walletService;
    private final PricingService pricingService;
    private final OrganizationLifecycleService organizationLifecycleService;

    public BulkIngestionService(
            JdbcTemplate jdbcTemplate,
            TenantContextService tenantContextService,
            ObjectMapper objectMapper,
            WalletService walletService,
            PricingService pricingService,
            OrganizationLifecycleService organizationLifecycleService) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantContextService = tenantContextService;
        this.objectMapper = objectMapper;
        this.walletService = walletService;
        this.pricingService = pricingService;
        this.organizationLifecycleService = organizationLifecycleService;
    }

    public record IngestedRow(
            int rowIndex,
            String recipientName,
            String recipientEmail,
            String courseName,
            LocalDate issueDate,
            Map<String, String> customFields,
            boolean valid,
            String validationError
    ) {}

    @Transactional
    public BatchJobResponseDto ingestSpreadsheet(
            UUID organizationId,
            UUID templateVersionId,
            MultipartFile file,
            String defaultCourseName,
            String duplicatePolicy
    ) throws Exception {
        if (organizationLifecycleService != null) {
            organizationLifecycleService.validateOrganizationActive(organizationId);
        }
        tenantContextService.applyTenantContext(organizationId);

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded spreadsheet file is empty.");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("File size exceeds strict ceiling of 20 MB.");
        }

        String originalFilename = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        List<IngestedRow> rows;

        if (originalFilename.endsWith(".csv")) {
            rows = parseCsv(file.getInputStream(), defaultCourseName);
        } else if (originalFilename.endsWith(".xlsx") || originalFilename.endsWith(".xls")) {
            rows = parseExcel(file.getInputStream(), defaultCourseName);
        } else {
            throw new IllegalArgumentException("Unsupported spreadsheet format. Please upload CSV or XLSX.");
        }

        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Spreadsheet contains no data rows.");
        }
        if (rows.size() > MAX_ROWS_CEILING) {
            throw new IllegalArgumentException("Spreadsheet exceeds maximum ceiling of 50,000 rows (found " + rows.size() + ").");
        }

        UUID batchId = UUID.randomUUID();
        Instant now = Instant.now();

        // Calculate and reserve required credits
        java.math.BigDecimal creditCost = pricingService.getEffectiveCreditCost(organizationId, "STANDARD");
        java.math.BigDecimal requiredCredits = creditCost.multiply(java.math.BigDecimal.valueOf(rows.size()));
        walletService.reserveCredits(organizationId, requiredCredits, batchId);

        int initialFailed = (int) rows.stream().filter(r -> !r.valid()).count();
        String initialStatus = (initialFailed == rows.size()) ? "FAILED" : "QUEUED";

        // 1. Insert batch_jobs
        jdbcTemplate.update(
                "INSERT INTO batch_jobs (id, organization_id, template_version_id, status, total_records, " +
                        "processed_records, successful_records, failed_records, credits_reserved, credits_charged, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?, 0.00, ?)",
                batchId, organizationId, templateVersionId, initialStatus, rows.size(), initialFailed, initialFailed, requiredCredits, Timestamp.from(now)
        );

        // 2. Batch insert job_tasks
        String insertTaskSql = "INSERT INTO job_tasks (id, organization_id, batch_job_id, row_index, priority, " +
                "row_data, status, error_message, retry_count, max_retries, fence_token, created_at) " +
                "VALUES (?, ?, ?, ?, 0, ?::jsonb, ?, ?, 0, 3, 0, ?)";

        List<Object[]> batchArgs = new ArrayList<>();
        for (IngestedRow row : rows) {
            UUID taskId = UUID.randomUUID();
            Map<String, Object> taskData = new HashMap<>();
            taskData.put("recipient_name", row.recipientName());
            taskData.put("recipient_email", row.recipientEmail());
            taskData.put("course_name", row.courseName());
            taskData.put("issue_date", row.issueDate() != null ? row.issueDate().toString() : LocalDate.now().toString());
            taskData.put("duplicate_policy", duplicatePolicy != null ? duplicatePolicy : "STRICT");
            if (row.customFields() != null) {
                taskData.put("custom_fields", row.customFields());
            }

            String status = row.valid() ? "PENDING" : "FAILED";
            String errorMsg = row.valid() ? null : row.validationError();
            String taskDataJson = objectMapper.writeValueAsString(taskData);

            batchArgs.add(new Object[]{
                    taskId,
                    organizationId,
                    batchId,
                    row.rowIndex(),
                    taskDataJson,
                    status,
                    errorMsg,
                    Timestamp.from(now)
            });
        }

        jdbcTemplate.batchUpdate(insertTaskSql, batchArgs);
        log.info("Ingested batch {} with {} tasks ({} invalid) for tenant {}", batchId, rows.size(), initialFailed, organizationId);

        return new BatchJobResponseDto(
                batchId,
                organizationId,
                templateVersionId,
                initialStatus,
                rows.size(),
                initialFailed,
                0,
                initialFailed,
                null,
                null,
                now
        );
    }

    private List<IngestedRow> parseCsv(InputStream in, String defaultCourseName) throws Exception {
        List<IngestedRow> results = new ArrayList<>();
        try (CSVReader reader = new CSVReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String[] headers = reader.readNext();
            if (headers == null || headers.length == 0) return results;

            Map<String, Integer> headerMap = mapHeaders(headers);

            String[] line;
            int rowIndex = 1;
            while ((line = reader.readNext()) != null) {
                if (isEmptyRow(line)) continue;
                results.add(mapRowToIngested(headerMap, line, rowIndex++, defaultCourseName));
            }
        }
        return results;
    }

    private List<IngestedRow> parseExcel(InputStream in, String defaultCourseName) throws Exception {
        List<IngestedRow> results = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(in)) {
            Sheet sheet = workbook.getSheetAt(0);
            if (sheet == null) return results;

            Iterator<Row> rowIter = sheet.iterator();
            if (!rowIter.hasNext()) return results;

            Row headerRow = rowIter.next();
            List<String> headerList = new ArrayList<>();
            for (Cell cell : headerRow) {
                headerList.add(getCellValue(cell));
            }

            Map<String, Integer> headerMap = mapHeaders(headerList.toArray(new String[0]));

            int rowIndex = 1;
            while (rowIter.hasNext()) {
                Row row = rowIter.next();
                List<String> values = new ArrayList<>();
                for (int i = 0; i < headerList.size(); i++) {
                    Cell cell = row.getCell(i);
                    values.add(cell != null ? getCellValue(cell) : "");
                }
                String[] line = values.toArray(new String[0]);
                if (isEmptyRow(line)) continue;
                results.add(mapRowToIngested(headerMap, line, rowIndex++, defaultCourseName));
            }
        }
        return results;
    }

    private Map<String, Integer> mapHeaders(String[] headers) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < headers.length; i++) {
            String h = headers[i].trim().toLowerCase();
            if (h.contains("name") || h.contains("student") || h.contains("attendee")) {
                map.putIfAbsent("name", i);
            } else if (h.contains("mail") || h.contains("email")) {
                map.putIfAbsent("email", i);
            } else if (h.contains("course") || h.contains("program") || h.contains("workshop") || h.contains("title")) {
                map.putIfAbsent("course", i);
            } else if (h.contains("date")) {
                map.putIfAbsent("date", i);
            } else {
                map.put("custom_" + h, i);
            }
        }
        return map;
    }

    private IngestedRow mapRowToIngested(Map<String, Integer> headerMap, String[] line, int rowIndex, String defaultCourse) {
        String name = getField(headerMap, line, "name");
        String email = getField(headerMap, line, "email");
        String course = getField(headerMap, line, "course");
        if (course.isBlank()) course = defaultCourse != null ? defaultCourse : "Default Program";

        String dateStr = getField(headerMap, line, "date");
        LocalDate date = parseDate(dateStr);

        Map<String, String> custom = new HashMap<>();
        headerMap.forEach((k, idx) -> {
            if (k.startsWith("custom_") && idx < line.length) {
                custom.put(k.substring(7), line[idx].trim());
            }
        });

        boolean valid = true;
        StringBuilder error = new StringBuilder();

        if (name.isBlank()) {
            valid = false;
            error.append("Recipient name is required. ");
        }
        if (email.isBlank() || !EMAIL_PATTERN.matcher(email).matches()) {
            valid = false;
            error.append("Valid recipient email is required. ");
        }

        return new IngestedRow(
                rowIndex,
                name,
                email,
                course,
                date,
                custom,
                valid,
                error.toString().trim()
        );
    }

    private String getField(Map<String, Integer> map, String[] line, String key) {
        Integer idx = map.get(key);
        if (idx != null && idx < line.length && line[idx] != null) {
            return line[idx].trim();
        }
        return "";
    }

    private boolean isEmptyRow(String[] line) {
        for (String s : line) {
            if (s != null && !s.trim().isEmpty()) return false;
        }
        return true;
    }

    private String getCellValue(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? cell.getLocalDateTimeCellValue().toLocalDate().toString()
                    : String.valueOf((long) cell.getNumericCellValue());
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> "";
        };
    }

    private LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return LocalDate.now();
        List<DateTimeFormatter> formatters = List.of(
                DateTimeFormatter.ISO_LOCAL_DATE,
                DateTimeFormatter.ofPattern("dd/MM/yyyy"),
                DateTimeFormatter.ofPattern("MM/dd/yyyy"),
                DateTimeFormatter.ofPattern("dd-MM-yyyy"),
                DateTimeFormatter.ofPattern("yyyy/MM/dd")
        );
        for (DateTimeFormatter fmt : formatters) {
            try {
                return LocalDate.parse(s.trim(), fmt);
            } catch (Exception ignored) {}
        }
        return LocalDate.now();
    }
}

