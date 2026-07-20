package com.itrhelper.controller;

import com.itrhelper.exception.ParsingException;
import com.itrhelper.model.ItrCheatSheet;
import com.itrhelper.service.CheatSheetService;
import com.itrhelper.service.export.ExcelExportService;
import com.itrhelper.service.export.PdfExportService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Single entry point for the frontend. Two responsibilities only:
 *   POST /api/generate  -> parse uploads, return the cheat sheet as JSON
 *   POST /api/export/{format} -> re-run generation and stream back a file
 *
 * The controller itself contains NO tax logic — it only validates inputs,
 * delegates to {@link CheatSheetService}, and translates
 * {@link ParsingException} into a structured 422 the frontend can render
 * next to the relevant upload slot.
 *
 * Note: because there's no session/database layer in this build, /export
 * re-parses the uploaded files rather than looking up a saved cheat sheet
 * by ID — fine for a single-user local tool, but the first thing to add
 * if this were turned into a hosted, multi-user service.
 */
@RestController
@RequestMapping("/api")
@CrossOrigin // relax for local dev; tighten to your actual frontend origin in production
public class FilingController {

    private final CheatSheetService cheatSheetService;
    private final PdfExportService pdfExportService;
    private final ExcelExportService excelExportService;

    public FilingController(CheatSheetService cheatSheetService,
                             PdfExportService pdfExportService,
                             ExcelExportService excelExportService) {
        this.cheatSheetService = cheatSheetService;
        this.pdfExportService = pdfExportService;
        this.excelExportService = excelExportService;
    }

    @PostMapping(value = "/generate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> generate(
            @RequestParam(defaultValue = "2025-26") String assessmentYear,
            @RequestParam(required = false) MultipartFile form16,
            @RequestParam(required = false) MultipartFile zerodhaPl,
            @RequestParam(required = false) MultipartFile iciciPl,
            @RequestParam(required = false) MultipartFile shareStatement) {

        try {
            ItrCheatSheet sheet = cheatSheetService.generate(assessmentYear, form16, zerodhaPl, iciciPl, shareStatement);
            return ResponseEntity.ok(sheet);
        } catch (ParsingException e) {
            return ResponseEntity.unprocessableEntity().body(errorBody(e));
        }
    }

    @PostMapping(value = "/export/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> exportPdf(
            @RequestParam(defaultValue = "2025-26") String assessmentYear,
            @RequestParam(required = false) MultipartFile form16,
            @RequestParam(required = false) MultipartFile zerodhaPl,
            @RequestParam(required = false) MultipartFile iciciPl,
            @RequestParam(required = false) MultipartFile shareStatement) {

        ItrCheatSheet sheet = cheatSheetService.generate(assessmentYear, form16, zerodhaPl, iciciPl, shareStatement);
        byte[] pdf = pdfExportService.export(sheet);
        return fileResponse(pdf, "itr2-cheat-sheet.pdf", MediaType.APPLICATION_PDF);
    }

    @PostMapping(value = "/export/excel", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> exportExcel(
            @RequestParam(defaultValue = "2025-26") String assessmentYear,
            @RequestParam(required = false) MultipartFile form16,
            @RequestParam(required = false) MultipartFile zerodhaPl,
            @RequestParam(required = false) MultipartFile iciciPl,
            @RequestParam(required = false) MultipartFile shareStatement) {

        ItrCheatSheet sheet = cheatSheetService.generate(assessmentYear, form16, zerodhaPl, iciciPl, shareStatement);
        byte[] excel = excelExportService.export(sheet);
        return fileResponse(excel, "itr2-cheat-sheet.xlsx",
                MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    }

    @ExceptionHandler(ParsingException.class)
    public ResponseEntity<Map<String, String>> handleParsingException(ParsingException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(errorBody(e));
    }

    private Map<String, String> errorBody(ParsingException e) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("document", e.getDocumentLabel());
        body.put("message", e.getMessage());
        return body;
    }

    private ResponseEntity<byte[]> fileResponse(byte[] bytes, String filename, MediaType mediaType) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(mediaType)
                .body(bytes);
    }
}
