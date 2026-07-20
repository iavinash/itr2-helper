package com.itrhelper.model;

import java.math.BigDecimal;

/**
 * ITR-2's Schedule CG requires capital gains to be split across the
 * FY's five statutory periods (not calendar quarters):
 *   Period 1: 01/04 - 15/06
 *   Period 2: 16/06 - 15/09
 *   Period 3: 16/09 - 15/12
 *   Period 4: 16/12 - 15/03
 *   Period 5: 16/03 - 31/03
 * This DTO holds one row of that table for a given gain type (STCG or LTCG).
 */
public class QuarterlyBreakdown {

    private String periodLabel;   // e.g. "16/12/2024 to 15/03/2025"
    private BigDecimal stcgAmount = BigDecimal.ZERO;
    private BigDecimal ltcgAmount = BigDecimal.ZERO;

    public QuarterlyBreakdown() {
    }

    public QuarterlyBreakdown(String periodLabel) {
        this.periodLabel = periodLabel;
    }

    public String getPeriodLabel() { return periodLabel; }
    public void setPeriodLabel(String periodLabel) { this.periodLabel = periodLabel; }
    public BigDecimal getStcgAmount() { return stcgAmount; }
    public void setStcgAmount(BigDecimal stcgAmount) { this.stcgAmount = stcgAmount; }
    public BigDecimal getLtcgAmount() { return ltcgAmount; }
    public void setLtcgAmount(BigDecimal ltcgAmount) { this.ltcgAmount = ltcgAmount; }
}
