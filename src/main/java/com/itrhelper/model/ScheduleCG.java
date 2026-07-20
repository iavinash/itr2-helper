package com.itrhelper.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Maps to ITR-2's "Schedule CG". Sourced from the merged, classified
 * transaction list produced by ZerodhaPlParser + IciciPlParser.
 */
public class ScheduleCG {

    /** Section A: STCG u/s 111A (STT-paid, equity/equity MF, holding <= 12 months). */
    private List<CheatSheetLine> sectionA_stcg111A = new ArrayList<>();

    /** Section B: LTCG u/s 112A (equity/equity MF, holding > 12 months). */
    private List<CheatSheetLine> sectionB_ltcg112A = new ArrayList<>();

    /** Itemised, ISIN-level rows for the 112A schedule tool (scrip-wise gain with grandfathering). */
    private List<CapitalGainEntry> scripWise112A = new ArrayList<>();

    /** The 5-period statutory breakdown table, "Information about accrual/receipt of Capital Gains". */
    private List<QuarterlyBreakdown> quarterlyBreakdown = new ArrayList<>();

    private BigDecimal totalStcg = BigDecimal.ZERO;
    private BigDecimal totalLtcg = BigDecimal.ZERO;

    public List<CheatSheetLine> getSectionA_stcg111A() { return sectionA_stcg111A; }
    public void setSectionA_stcg111A(List<CheatSheetLine> v) { this.sectionA_stcg111A = v; }
    public List<CheatSheetLine> getSectionB_ltcg112A() { return sectionB_ltcg112A; }
    public void setSectionB_ltcg112A(List<CheatSheetLine> v) { this.sectionB_ltcg112A = v; }
    public List<CapitalGainEntry> getScripWise112A() { return scripWise112A; }
    public void setScripWise112A(List<CapitalGainEntry> v) { this.scripWise112A = v; }
    public List<QuarterlyBreakdown> getQuarterlyBreakdown() { return quarterlyBreakdown; }
    public void setQuarterlyBreakdown(List<QuarterlyBreakdown> v) { this.quarterlyBreakdown = v; }
    public BigDecimal getTotalStcg() { return totalStcg; }
    public void setTotalStcg(BigDecimal totalStcg) { this.totalStcg = totalStcg; }
    public BigDecimal getTotalLtcg() { return totalLtcg; }
    public void setTotalLtcg(BigDecimal totalLtcg) { this.totalLtcg = totalLtcg; }
}
