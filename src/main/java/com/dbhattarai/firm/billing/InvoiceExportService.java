package com.dbhattarai.firm.billing;

import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ResourceNotFoundException;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.User;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFFormulaEvaluator;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service generating Excel ({@code .xlsx}) and CSV invoice exports using Apache POI and Apache Commons CSV.
 */
@Service
public class InvoiceExportService {

    private static final String TEMPLATE_PATH = "templates/invoices/invoice_template.xlsx";
    private static final String[] CSV_HEADERS = {
        "Invoice Number",
        "Issue Date",
        "Due Date",
        "Client Name",
        "PAN",
        "GSTIN",
        "Task Title",
        "Subtotal",
        "GST Rate",
        "GST Amount",
        "Total Amount",
        "Status"
    };

    private final InvoiceRepository invoiceRepository;

    public InvoiceExportService(InvoiceRepository invoiceRepository) {
        this.invoiceRepository = invoiceRepository;
    }

    /**
     * Populates {@code templates/invoices/invoice_template.xlsx} with invoice data,
     * evaluates all workbook formulas, and returns the resulting {@code .xlsx} bytes.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public byte[] exportInvoiceXlsx(Long invoiceId) {
        Invoice invoice = invoiceRepository.findWithDetailsById(invoiceId)
            .orElseThrow(() -> new ResourceNotFoundException("Invoice not found: " + invoiceId));

        ClassPathResource templateResource = new ClassPathResource(TEMPLATE_PATH);
        try (
            InputStream templateStream = templateResource.getInputStream();
            XSSFWorkbook workbook = new XSSFWorkbook(templateStream);
            ByteArrayOutputStream out = new ByteArrayOutputStream()
        ) {
            Sheet sheet = workbook.getSheetAt(0);
            populateInvoiceSheet(sheet, invoice);
            XSSFFormulaEvaluator.evaluateAllFormulaCells(workbook);
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate XLSX invoice export for invoice " + invoiceId, ex);
        }
    }

    /**
     * Generates UTF-8 CSV bytes for either a single invoice or all invoices when {@code optionalInvoiceId} is null.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public byte[] exportInvoicesCsv(Long optionalInvoiceId) {
        List<Invoice> invoices;
        if (optionalInvoiceId != null) {
            Invoice single = invoiceRepository.findWithDetailsById(optionalInvoiceId)
                .orElseThrow(() -> new ResourceNotFoundException("Invoice not found: " + optionalInvoiceId));
            invoices = List.of(single);
        } else {
            invoices = invoiceRepository.findAllByOrderByCreatedAtDescIdDesc();
        }

        CSVFormat csvFormat = CSVFormat.DEFAULT.builder()
            .setHeader(CSV_HEADERS)
            .get();

        try (
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            CSVPrinter printer = new CSVPrinter(writer, csvFormat)
        ) {
            for (Invoice invoice : invoices) {
                Client client = invoice.getClient();
                Task task = invoice.getTask();

                printer.printRecord(
                    safeText(invoice.getInvoiceNumber()),
                    invoice.getIssueDate() != null ? invoice.getIssueDate().toString() : "",
                    invoice.getDueDate() != null ? invoice.getDueDate().toString() : "",
                    client != null ? safeText(client.getName()) : "",
                    client != null ? safeText(client.getPan()) : "",
                    client != null ? safeText(client.getGstin()) : "",
                    task != null ? safeText(task.getTitle()) : "",
                    formatDecimal(invoice.getSubtotal()),
                    formatDecimal(invoice.getGstRate()),
                    formatDecimal(invoice.getGstAmount()),
                    formatDecimal(invoice.getTotalAmount()),
                    invoice.getStatus() != null ? invoice.getStatus().name() : ""
                );
            }
            printer.flush();
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate CSV invoice export", ex);
        }
    }

    private void populateInvoiceSheet(Sheet sheet, Invoice invoice) {
        Client client = invoice.getClient();
        Task task = invoice.getTask();
        User createdBy = invoice.getCreatedBy();

        // Metadata block (Rows 5-6 in 1-based Excel coordinates)
        setStringCell(sheet, 4, 1, safeText(invoice.getInvoiceNumber()));
        setStringCell(sheet, 4, 3, invoice.getIssueDate() != null ? invoice.getIssueDate().toString() : "");
        setStringCell(sheet, 5, 1, invoice.getStatus() != null ? invoice.getStatus().name() : "");
        setStringCell(sheet, 5, 3, invoice.getDueDate() != null ? invoice.getDueDate().toString() : "On Receipt");

        // Client details block (Rows 8-10 in 1-based Excel coordinates)
        setStringCell(sheet, 7, 1, client != null ? safeText(client.getName()) : "");
        setStringCell(sheet, 7, 3, client != null ? formatOfficeHub(client.getOfficeHub()) : "");
        setStringCell(sheet, 8, 1, client != null && hasText(client.getPan()) ? client.getPan() : "N/A");
        setStringCell(sheet, 8, 3, client != null && hasText(client.getGstin()) ? client.getGstin() : "Unregistered");
        setStringCell(sheet, 9, 1, client != null ? safeText(client.getPhone()) : "");
        setStringCell(sheet, 9, 3, client != null ? safeText(client.getEmail()) : "");

        // Line item & tax calculation cells (Rows 13-17; D14/D16/D17 carry workbook formulas)
        String serviceDescription = resolveServiceDescription(task);
        setNumericCell(sheet, 12, 0, 1.0);
        setStringCell(sheet, 12, 1, serviceDescription);
        setNumericCell(sheet, 12, 3, toDouble(invoice.getSubtotal()));
        setNumericCell(sheet, 14, 3, toDouble(invoice.getGstRate()));

        // Notes & signatory (Rows 19-20)
        setStringCell(sheet, 18, 1, hasText(invoice.getNotes()) ? invoice.getNotes() : "Thank you for your engagement with D Bhattarai & Co.");
        setStringCell(sheet, 19, 1, createdBy != null && hasText(createdBy.getFullName()) ? createdBy.getFullName() : "Partner Desk");
    }

    private static String resolveServiceDescription(Task task) {
        if (task == null) {
            return "Professional Chartered Accountancy & Advisory Services";
        }
        String title = safeText(task.getTitle());
        String description = safeText(task.getDescription());
        if (description.isEmpty()) {
            return title;
        }
        return title + " — " + description;
    }

    private static void setStringCell(Sheet sheet, int rowIndex, int colIndex, String value) {
        Cell cell = getOrCreateCell(sheet, rowIndex, colIndex);
        cell.setCellValue(value);
    }

    private static void setNumericCell(Sheet sheet, int rowIndex, int colIndex, double value) {
        Cell cell = getOrCreateCell(sheet, rowIndex, colIndex);
        cell.setCellValue(value);
    }

    private static Cell getOrCreateCell(Sheet sheet, int rowIndex, int colIndex) {
        Row row = sheet.getRow(rowIndex);
        if (row == null) {
            row = sheet.createRow(rowIndex);
        }
        Cell cell = row.getCell(colIndex);
        if (cell == null) {
            cell = row.createCell(colIndex);
        }
        return cell;
    }

    private static double toDouble(BigDecimal value) {
        return value != null ? value.setScale(2, RoundingMode.HALF_UP).doubleValue() : 0.0;
    }

    private static String formatDecimal(BigDecimal value) {
        return value != null ? value.setScale(2, RoundingMode.HALF_UP).toPlainString() : "0.00";
    }

    private static String formatOfficeHub(String hub) {
        if (!hasText(hub)) {
            return "Guwahati";
        }
        return switch (hub.trim().toLowerCase()) {
            case "naharlagun" -> "Naharlagun (Arunachal Pradesh)";
            case "guwahati" -> "Guwahati (Assam)";
            default -> hub.trim();
        };
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String safeText(String value) {
        return value != null ? value : "";
    }
}
