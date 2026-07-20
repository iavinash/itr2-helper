package com.itrhelper.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps to ITR-2's "Schedule Salary". Sourced entirely from Form 16 Part B.
 */
public class ScheduleSalary {
    private List<CheatSheetLine> lines = new ArrayList<>();

    /** Kept separately (in addition to `lines`) so CheatSheetService can reuse the net figure elsewhere, e.g. Schedule AL income threshold check. */
    private java.math.BigDecimal netSalary;

    public List<CheatSheetLine> getLines() { return lines; }
    public void setLines(List<CheatSheetLine> lines) { this.lines = lines; }
    public java.math.BigDecimal getNetSalary() { return netSalary; }
    public void setNetSalary(java.math.BigDecimal netSalary) { this.netSalary = netSalary; }
}
