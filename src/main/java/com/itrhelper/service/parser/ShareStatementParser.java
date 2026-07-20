package com.itrhelper.service.parser;

import com.itrhelper.exception.ParsingException;
import org.apache.poi.ss.usermodel.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Parses the "unsold shares" statement — an equity-plan portal export
 * (E*Trade "Holdings"/"My Awards", Shareworks, Computershare, Fidelity NetBenefits,
 * or an employer-issued RSU/ESOP tracker) listing vested-but-unsold grants.
 *
 * FORMAT SUPPORTED: a TABLE with a header row — .xlsx, .csv, or tab/comma
 * delimited .txt. Column headers are matched by keyword, order-independent,
 * so it tolerates the usual differences between providers. Recognised
 * columns:
 *
 *   Required:  Entity/Company name | Country of incorporation | Vest/Grant Date | Shares
 *   Strongly recommended for Schedule FA accuracy:
 *              Cost/FMV at acquisition | Peak Value during the year | Closing Value | Currency
 *
 * WHY NOT JUST A PDF: Schedule FA needs peak value and closing value for
 * the CALENDAR year, which is a price-history fact, not something present
 * in a generic point-in-time PDF holdings snapshot. A tabular export is
 * the only realistic way to get those two figures from a document at all
 * — either because your equity plan portal prints them directly (most
 * providers do have a "tax year summary" or "FA support" download with
 * these columns), or because you fill them in yourself after checking your
 * portal's month-by-month statements for the highest balance in the
 * calendar year. A bare PDF/plain-text upload is still accepted as a
 * fallback, but only reliably yields cost-of-acquisition data — peak/
 * closing values will be flagged for manual entry in that case.
 */
@Service
public class ShareStatementParser {

    private static final List<String> KNOWN_FOREIGN_JURISDICTIONS = List.of(
            "usa", "united states", "u.s.", "delaware", "california",
            "uk", "united kingdom", "singapore", "ireland", "cayman"
    );

    private static final String[] ENTITY_KEYS = {"entity", "company", "employer", "issuer"};
    private static final String[] COUNTRY_KEYS = {"country", "jurisdiction", "domicile"};
    private static final String[] DATE_KEYS = {"vest date", "grant date", "acquisition date", "date"};
    private static final String[] SHARES_KEYS = {"shares", "quantity", "units"};
    private static final String[] COST_KEYS = {"cost", "fmv at grant", "fmv at vest", "acquisition value", "grant value"};
    private static final String[] PEAK_KEYS = {"peak value", "peak balance", "highest value", "max value"};
    private static final String[] CLOSING_KEYS = {"closing value", "closing balance", "year end value", "balance as on 31 dec", "balance as on dec 31"};
    private static final String[] CURRENCY_KEYS = {"currency", "ccy"};

    public static class ShareGrant {
        public String entityName;
        public String country;
        public LocalDate acquisitionDate;
        public BigDecimal numberOfShares;
        public BigDecimal costOfAcquisition;   // in original currency
        public BigDecimal peakValue;           // in original currency, calendar-year peak — null if not supplied
        public BigDecimal closingValue;        // in original currency, calendar-year close — null if not supplied
        public String currency;                // "USD", "INR", etc. — best-effort detected
        public boolean foreign;
    }

    public List<ShareGrant> parse(MultipartFile file) {
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();

        List<String[]> table;
        if (filename.endsWith(".xlsx") || filename.endsWith(".xls")) {
            table = readExcelTable(file);
        } else if (filename.endsWith(".pdf")) {
            table = readPdfTableByColumnGaps(file);
        } else {
            table = readDelimitedText(readPlainText(file));
        }

        Map<String, Integer> columnIndex = locateHeaderRow(table);
        int headerRowIdx = columnIndex.remove("__rowIndex__");

        List<ShareGrant> grants = new ArrayList<>();
        for (int r = headerRowIdx + 1; r < table.size(); r++) {
            String[] row = table.get(r);
            String entity = get(row, columnIndex.get("entity"));
            if (entity == null || entity.isBlank()) continue;

            ShareGrant grant = new ShareGrant();
            grant.entityName = entity.trim();
            grant.country = orDefault(get(row, columnIndex.get("country")), "");
            grant.acquisitionDate = parseFlexibleDate(get(row, columnIndex.get("date")));
            grant.numberOfShares = parseDecimal(get(row, columnIndex.get("shares")));
            grant.costOfAcquisition = parseDecimal(get(row, columnIndex.get("cost")));
            grant.peakValue = parseDecimal(get(row, columnIndex.get("peak")));
            grant.closingValue = parseDecimal(get(row, columnIndex.get("closing")));
            grant.currency = detectCurrency(get(row, columnIndex.get("currency")), get(row, columnIndex.get("cost")), grant.country);
            grant.foreign = isForeignJurisdiction(grant.country) || "USD".equals(grant.currency);

            grants.add(grant);
        }

        if (grants.isEmpty()) {
            throw new ParsingException("Share Statement",
                    "Couldn't find any recognisable grant rows. Upload the statement as a table (Excel/CSV) with a header row "
                    + "containing at least: Entity/Company, Country, Vest/Grant Date, Shares. Add Peak Value / Closing Value / "
                    + "Currency columns if your equity plan portal provides them — otherwise those will need manual entry for Schedule FA.");
        }
        return grants;
    }

    // --- table extraction from different source formats ---------------------

    private List<String[]> readExcelTable(MultipartFile file) {
        try (InputStream is = file.getInputStream(); Workbook workbook = WorkbookFactory.create(is)) {
            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();
            List<String[]> rows = new ArrayList<>();
            int maxCol = 0;
            for (Row row : sheet) maxCol = Math.max(maxCol, row.getLastCellNum());
            for (Row row : sheet) {
                String[] cells = new String[maxCol];
                for (int c = 0; c < maxCol; c++) {
                    Cell cell = row.getCell(c);
                    cells[c] = cell == null ? "" : formatter.formatCellValue(cell).trim();
                }
                rows.add(cells);
            }
            return rows;
        } catch (IOException e) {
            throw new ParsingException("Share Statement", "Could not open the file as an Excel workbook.", e);
        }
    }

    /**
     * Extracts a table from a formatted PDF statement (EquatePlus/Computershare,
     * E*Trade, Shareworks, etc.) where columns are visually aligned by whitespace
     * rather than separated by an actual delimiter character. PDFTextStripper's
     * default output collapses most of that alignment, so plain comma/tab/pipe
     * splitting (as used for real CSV/TXT input) doesn't reconstruct columns
     * reliably here.
     *
     * Technique: use PDFTextStripper.writeString(text, textPositions) to capture
     * each word's x-coordinate, group words into lines by y-coordinate, then
     * split each line into columns wherever the horizontal gap between two
     * consecutive words is unusually large relative to normal word-spacing on
     * that line (a "ragged whitespace" heuristic — the standard approach for
     * recovering tabular structure from PDF text, since real column boundaries
     * show up as gaps 3-4x wider than a normal space).
     *
     * This is still a heuristic, not a guarantee — a PDF with an unusual layout
     * (rotated text, multi-line cells, merged headers) can still defeat it. If
     * this keeps failing on your actual statement, the safest fallback is
     * transcribing the handful of grant rows into a simple CSV by hand using the
     * column format described in the class javadoc — RSU/ESOP statements rarely
     * have more than a few grants, so this is usually a five-minute job.
     */
    private List<String[]> readPdfTableByColumnGaps(MultipartFile file) {
        List<List<TextPosition>> lines = new ArrayList<>();

        try (PDDocument document = Loader.loadPDF(file.getBytes())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                private List<TextPosition> currentLine = new ArrayList<>();
                private float lastY = -1;

                @Override
                protected void writeString(String text, List<TextPosition> textPositions) {
                    for (TextPosition tp : textPositions) {
                        if (lastY >= 0 && Math.abs(tp.getY() - lastY) > tp.getHeight() * 0.6f) {
                            if (!currentLine.isEmpty()) {
                                lines.add(currentLine);
                                currentLine = new ArrayList<>();
                            }
                        }
                        currentLine.add(tp);
                        lastY = tp.getY();
                    }
                }

                @Override
                protected void endDocument(org.apache.pdfbox.pdmodel.PDDocument doc) {
                    if (!currentLine.isEmpty()) lines.add(currentLine);
                }
            };
            stripper.setSortByPosition(true);
            stripper.getText(document); // triggers writeString callbacks above; return value unused
        } catch (IOException e) {
            throw new ParsingException("Share Statement", "Could not read the PDF — is it a scanned image with no text layer?", e);
        }

        List<String[]> rows = new ArrayList<>();
        for (List<TextPosition> line : lines) {
            if (line.isEmpty()) continue;
            rows.add(splitLineIntoColumns(line));
        }
        return rows;
    }

    /** Splits one line's character positions into column strings wherever the gap to the next character is well beyond normal letter/word spacing. */
    private String[] splitLineIntoColumns(List<TextPosition> line) {
        List<String> columns = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        float avgCharWidth = (float) line.stream().mapToDouble(TextPosition::getWidth).average().orElse(5.0);
        float gapThreshold = avgCharWidth * 2.5f; // gaps wider than ~2.5 average characters => new column

        Float prevEndX = null;
        for (TextPosition tp : line) {
            if (prevEndX != null && (tp.getX() - prevEndX) > gapThreshold) {
                columns.add(current.toString().trim());
                current = new StringBuilder();
            }
            current.append(tp.getUnicode());
            prevEndX = tp.getX() + tp.getWidth();
        }
        if (current.length() > 0) columns.add(current.toString().trim());
        return columns.toArray(new String[0]);
    }

    private String readPlainText(MultipartFile file) {
        try {
            return new String(file.getBytes());
        } catch (IOException e) {
            throw new ParsingException("Share Statement", "Could not read the uploaded file.", e);
        }
    }

    /** Splits each line on whichever of comma/tab/pipe appears most consistently — tolerant of CSV, TSV, or pipe-delimited exports. */
    private List<String[]> readDelimitedText(String text) {
        String[] lines = text.split("\\r?\\n");
        char delimiter = detectDelimiter(lines);
        List<String[]> rows = new ArrayList<>();
        for (String line : lines) {
            if (line.trim().isEmpty()) continue;
            rows.add(line.split(java.util.regex.Pattern.quote(String.valueOf(delimiter))));
        }
        return rows;
    }

    private char detectDelimiter(String[] lines) {
        char[] candidates = {',', '\t', '|'};
        char best = ',';
        int bestScore = -1;
        for (char c : candidates) {
            int score = 0;
            for (String line : lines) {
                if (line.isBlank()) continue;
                score += (int) line.chars().filter(ch -> ch == c).count();
            }
            if (score > bestScore) { bestScore = score; best = c; }
        }
        return best;
    }

    // --- header detection (works on the String[][] table regardless of source) ---

    private Map<String, Integer> locateHeaderRow(List<String[]> table) {
        int lastScanRow = Math.min(table.size() - 1, 20);
        for (int r = 0; r <= lastScanRow; r++) {
            String[] row = table.get(r);
            Map<String, Integer> candidate = new HashMap<>();
            for (int c = 0; c < row.length; c++) {
                String value = row[c] == null ? "" : row[c].trim().toLowerCase();
                if (value.isEmpty()) continue;
                matchColumn(value, ENTITY_KEYS, "entity", c, candidate);
                matchColumn(value, COUNTRY_KEYS, "country", c, candidate);
                matchColumn(value, DATE_KEYS, "date", c, candidate);
                matchColumn(value, SHARES_KEYS, "shares", c, candidate);
                matchColumn(value, COST_KEYS, "cost", c, candidate);
                matchColumn(value, PEAK_KEYS, "peak", c, candidate);
                matchColumn(value, CLOSING_KEYS, "closing", c, candidate);
                matchColumn(value, CURRENCY_KEYS, "currency", c, candidate);
            }
            if (candidate.containsKey("entity") && candidate.containsKey("shares")) {
                candidate.put("__rowIndex__", r);
                return candidate;
            }
        }
        throw new ParsingException("Share Statement",
                "Couldn't find a header row with at least an Entity/Company column and a Shares column in the first 20 rows.");
    }

    private void matchColumn(String cellValue, String[] keys, String fieldName, int columnIndex, Map<String, Integer> out) {
        if (out.containsKey(fieldName)) return;
        for (String key : keys) {
            if (cellValue.contains(key)) { out.put(fieldName, columnIndex); return; }
        }
    }

    // --- field-level helpers --------------------------------------------------

    private String get(String[] row, Integer idx) {
        if (idx == null || idx >= row.length) return null;
        String v = row[idx];
        return (v == null || v.isBlank()) ? null : v.trim();
    }

    private String orDefault(String v, String def) { return v == null ? def : v; }

    private BigDecimal parseDecimal(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replaceAll("[₹$,\\s]", "");
        if (cleaned.isEmpty()) return null;
        try {
            return new BigDecimal(cleaned);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String detectCurrency(String currencyCol, String costCol, String country) {
        if (currencyCol != null) {
            String c = currencyCol.trim().toUpperCase();
            if (c.contains("USD") || c.equals("$")) return "USD";
            if (c.contains("INR") || c.equals("₹")) return "INR";
            if (!c.isBlank()) return c;
        }
        if (costCol != null && costCol.contains("$")) return "USD";
        if (costCol != null && costCol.contains("₹")) return "INR";
        return isForeignJurisdiction(country) ? "USD" : "INR";
    }

    private boolean isForeignJurisdiction(String country) {
        if (country == null) return false;
        String c = country.toLowerCase(Locale.ROOT);
        return KNOWN_FOREIGN_JURISDICTIONS.stream().anyMatch(c::contains);
    }

    private LocalDate parseFlexibleDate(String raw) {
        if (raw == null) return null;
        String[] patterns = {"d-MMM-yyyy", "dd-MMM-yyyy", "d/M/yyyy", "dd/MM/yyyy", "MM/dd/yyyy", "d-M-yyyy", "yyyy-MM-dd"};
        for (String p : patterns) {
            try {
                return LocalDate.parse(raw.trim(), DateTimeFormatter.ofPattern(p, Locale.ENGLISH));
            } catch (Exception ignored) { /* try next pattern */ }
        }
        return null;
    }
}
