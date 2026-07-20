package com.itrhelper.model;

import java.math.BigDecimal;

/**
 * One row of the rendered cheat sheet: a single field the user needs to
 * type into the official ITR-2 utility.
 *
 * This is the atomic unit the frontend renders for every schedule
 * (Salary, CG, FA, AL, TDS...). Keeping every schedule as a List<CheatSheetLine>
 * means the frontend can render them all with one generic component instead
 * of one bespoke UI per schedule.
 */
public class CheatSheetLine {

    /** e.g. "B1", "Sl. No 5", "5(a)" — the literal field/row number on the ITR-2 utility, if it has one. */
    private String formFieldRef;

    /** Human label matching the ITR-2 utility's own wording, e.g. "Standard deduction u/s 16(ia)". */
    private String label;

    /** The exact value to type in. Kept as BigDecimal for amounts; formatted to string at render time. */
    private BigDecimal amount;

    /** For non-numeric fields (ISIN, country code, entity name) where amount doesn't apply. */
    private String textValue;

    /** Explains how this number was derived, e.g. "Sum of STCG (111A) from Zerodha + ICICI Direct P&L". */
    private String sourceNote;

    /** true if the parser could not confidently compute this and the user should double check / fill manually. */
    private boolean needsReview;

    public CheatSheetLine() {
    }

    public CheatSheetLine(String formFieldRef, String label, BigDecimal amount, String sourceNote) {
        this.formFieldRef = formFieldRef;
        this.label = label;
        this.amount = amount;
        this.sourceNote = sourceNote;
    }

    public static CheatSheetLine text(String formFieldRef, String label, String textValue, String sourceNote) {
        CheatSheetLine line = new CheatSheetLine();
        line.formFieldRef = formFieldRef;
        line.label = label;
        line.textValue = textValue;
        line.sourceNote = sourceNote;
        return line;
    }

    public static CheatSheetLine flagged(String formFieldRef, String label, String sourceNote) {
        CheatSheetLine line = new CheatSheetLine();
        line.formFieldRef = formFieldRef;
        line.label = label;
        line.sourceNote = sourceNote;
        line.needsReview = true;
        return line;
    }

    // --- getters / setters ---
    public String getFormFieldRef() { return formFieldRef; }
    public void setFormFieldRef(String formFieldRef) { this.formFieldRef = formFieldRef; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getTextValue() { return textValue; }
    public void setTextValue(String textValue) { this.textValue = textValue; }
    public String getSourceNote() { return sourceNote; }
    public void setSourceNote(String sourceNote) { this.sourceNote = sourceNote; }
    public boolean isNeedsReview() { return needsReview; }
    public void setNeedsReview(boolean needsReview) { this.needsReview = needsReview; }
}
