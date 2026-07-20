package com.itrhelper.service.parser;

import com.itrhelper.exception.ParsingException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts the figures ITR-2's Schedule Salary / Schedule TDS1 need out of
 * a Form 16 PDF (Part A + Part B).
 *
 * HOW THIS WORKS
 * Form 16 has no single standard machine-readable layout across employers —
 * every payroll vendor (ADP, Zeta, Keka, in-house SAP exports, etc.) lays the
 * PDF out slightly differently. Rather than pretend we can parse every
 * variant perfectly, this parser:
 *   1. Extracts all text from the PDF (PDFBox PDFTextStripper).
 *   2. Runs a set of tolerant regex patterns against that text, built around
 *      the *statutory section labels* (Sec 17(1), Sec 10, 80C, u/s 16(ia),
 *      etc.) which ARE standardised across all Form 16 formats because
 *      they're mandated by the Income Tax Rules — only the surrounding
 *      layout/whitespace varies.
 *   3. Anything it can't find with high confidence is left null and the
 *      caller (CheatSheetService) turns that into a `needsReview` line
 *      instead of guessing.
 *
 * This is deliberately conservative: for a tax filing tool, a blank field
 * the user notices and fills in manually is far safer than a wrong number
 * they don't double-check.
 */
@Service
public class Form16Parser {

    // Matches "Rs. 12,34,567" / "₹12,34,567.00" / "12,34,567" style Indian-format numbers.
    private static final String AMOUNT = "[₹Rs.\\s]*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)";

    private static final Pattern GROSS_SALARY_17_1 = Pattern.compile(
            "(?:Salary as per (?:provisions|section) 17\\(1\\)|Sec(?:tion)?\\.?\\s*17\\(1\\))[^\\d₹]{0,40}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    // Section 17(2) — "value of perquisites" — is a SEPARATE limb of gross salary
    // from 17(1), commonly itemised in its own breakup table (rent-free accommodation,
    // company car, ESOP/stock options, etc.) with a grand total line. RSU vesting
    // shows up here under a label like "stock options (non-qualified options) other
    // than ESOP" — this pattern targets the TOTAL line for 17(2), not the individual
    // perquisite rows, since ITR-2's Schedule Salary wants the aggregate.
    private static final Pattern GROSS_PERQUISITES_17_2 = Pattern.compile(
            "(?:Total )?[Vv]alue of perquisites[^\\d₹]{0,40}(?:u/s|under section)?\\s*17\\(2\\)[^\\d₹]{0,40}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EXEMPT_ALLOWANCE_10 = Pattern.compile(
            "(?:Total amount of exemption|Allowances exempt)[^\\d₹]{0,60}(?:u/s|under section)\\s*10[^\\d₹]{0,40}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern STANDARD_DEDUCTION_16IA = Pattern.compile(
            "Standard [Dd]eduction[^\\d₹]{0,40}(?:u/s|under section)\\s*16\\s*\\(\\s*ia\\s*\\)[^\\d₹]{0,40}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DEDUCTION_80C = Pattern.compile(
            "(?:Deduction\\s*)?(?:u/s|under section)?\\s*80C[^\\d₹]{0,60}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DEDUCTION_80D = Pattern.compile(
            "(?:Deduction\\s*)?(?:u/s|under section)?\\s*80D[^\\d₹]{0,60}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern TOTAL_TDS = Pattern.compile(
            "Total(?: amount of)? (?:tax deducted|TDS|Tax Paid)[^\\d₹]{0,60}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    // Fallback: Form 16 Part A's quarterly "Summary of amount paid/credited and tax
    // deducted at source" table ends with a grand-total row under a "Total (Rs.)"
    // column header. Used only if TOTAL_TDS above doesn't match, since "Total (Rs.)"
    // alone is a common enough phrase elsewhere that we don't want it winning by default.
    private static final Pattern QUARTERLY_TOTAL_TDS_FALLBACK = Pattern.compile(
            "Total\\s*\\(Rs\\.?\\)[^\\d₹]{0,20}" + AMOUNT,
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EMPLOYER_TAN = Pattern.compile("TAN(?: of the [Dd]eductor)?\\s*[:\\-]?\\s*([A-Z]{4}[0-9]{5}[A-Z])");
    private static final Pattern EMPLOYER_NAME = Pattern.compile("Name and address of the [Ee]mployer\\s*[:\\-]?\\s*([^\\n]{3,80})");

    public static class Form16Data {
        public BigDecimal grossSalary17_1;
        public BigDecimal grossPerquisites17_2;
        public BigDecimal exemptAllowances10;
        public BigDecimal standardDeduction16ia;
        public BigDecimal deduction80C;
        public BigDecimal deduction80D;
        public BigDecimal totalTdsDeducted;
        public String employerName;
        public String employerTan;

        /** Fields we could not find in the text; CheatSheetService flags these for manual entry. */
        public Map<String, Boolean> missingFields = new LinkedHashMap<>();
    }

    public Form16Data parse(MultipartFile file) {
        String text;
        try (PDDocument document = Loader.loadPDF(file.getBytes())) {
            PDFTextStripper stripper = new PDFTextStripper();
            // Form 16 text tends to wrap oddly across the printed table borders;
            // sortByPosition helps keep label/value pairs on the same logical line.
            stripper.setSortByPosition(true);
            text = stripper.getText(document);
        } catch (IOException e) {
            throw new ParsingException("Form 16", "Could not read the PDF — is it a scanned image with no text layer? Try re-exporting from the payroll portal.", e);
        }

        if (text == null || text.isBlank()) {
            throw new ParsingException("Form 16", "No extractable text found. This looks like a scanned/image-only PDF — OCR isn't wired up in this build, so please upload a text-based Form 16.");
        }

        Form16Data data = new Form16Data();

        data.grossSalary17_1 = extractAmount(text, GROSS_SALARY_17_1, data, "grossSalary17_1");

        // Unlike grossSalary17_1, a missing 17(2) figure is NOT flagged as an error —
        // most salaried employees genuinely have zero taxable perquisites, so a Form 16
        // without this line is the common case, not a parsing failure. If you DO have
        // RSU/ESOP/other perquisites and this comes back as 0, that's the one case worth
        // double-checking against the PDF's perquisite breakup table.
        Matcher perqMatcher = GROSS_PERQUISITES_17_2.matcher(text);
        if (perqMatcher.find()) {
            try {
                data.grossPerquisites17_2 = new BigDecimal(perqMatcher.group(1).replace(",", ""));
            } catch (NumberFormatException ignored) {
                data.grossPerquisites17_2 = BigDecimal.ZERO;
            }
        } else {
            data.grossPerquisites17_2 = BigDecimal.ZERO;
        }

        data.exemptAllowances10 = extractAmount(text, EXEMPT_ALLOWANCE_10, data, "exemptAllowances10");
        data.standardDeduction16ia = extractAmount(text, STANDARD_DEDUCTION_16IA, data, "standardDeduction16ia");
        data.deduction80C = extractAmount(text, DEDUCTION_80C, data, "deduction80C");
        data.deduction80D = extractAmount(text, DEDUCTION_80D, data, "deduction80D");
        data.totalTdsDeducted = extractAmount(text, TOTAL_TDS, data, "totalTdsDeducted");
        if (data.totalTdsDeducted == null) {
            // try the fallback and, if it works, clear the "missing" flag the first attempt set
            Matcher fallback = QUARTERLY_TOTAL_TDS_FALLBACK.matcher(text);
            if (fallback.find()) {
                try {
                    data.totalTdsDeducted = new BigDecimal(fallback.group(1).replace(",", ""));
                    data.missingFields.remove("totalTdsDeducted");
                } catch (NumberFormatException ignored) {
                    // leave as missing/flagged
                }
            }
        }

        Matcher tanMatcher = EMPLOYER_TAN.matcher(text);
        if (tanMatcher.find()) {
            data.employerTan = tanMatcher.group(1);
        }
        Matcher nameMatcher = EMPLOYER_NAME.matcher(text);
        if (nameMatcher.find()) {
            data.employerName = nameMatcher.group(1).trim();
        }

        // Standard deduction u/s 16(ia) is a fixed statutory amount (₹50,000 for the
        // years this tool targets) if Form 16 doesn't print it explicitly as a line item.
        if (data.standardDeduction16ia == null) {
            data.standardDeduction16ia = new BigDecimal("50000");
            data.missingFields.remove("standardDeduction16ia"); // we have a confident default, not a gap
        }

        return data;
    }

    private BigDecimal extractAmount(String text, Pattern pattern, Form16Data data, String fieldKey) {
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            String raw = matcher.group(1).replace(",", "");
            try {
                return new BigDecimal(raw);
            } catch (NumberFormatException ignored) {
                // fall through to "not found"
            }
        }
        data.missingFields.put(fieldKey, true);
        return null;
    }
}
