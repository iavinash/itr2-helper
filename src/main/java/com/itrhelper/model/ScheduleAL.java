package com.itrhelper.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps to ITR-2's "Schedule AL" (Assets & Liabilities), which is mandatory
 * only when total income exceeds ₹50 lakh. CheatSheetService decides
 * `applicable` based on the computed total income; if not applicable the
 * frontend just shows a "not required this year" note instead of the table.
 */
public class ScheduleAL {
    private boolean applicable;
    private List<CheatSheetLine> movableAssetLines = new ArrayList<>();

    public boolean isApplicable() { return applicable; }
    public void setApplicable(boolean applicable) { this.applicable = applicable; }
    public List<CheatSheetLine> getMovableAssetLines() { return movableAssetLines; }
    public void setMovableAssetLines(List<CheatSheetLine> movableAssetLines) { this.movableAssetLines = movableAssetLines; }
}
