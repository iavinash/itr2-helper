package com.itrhelper.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps to ITR-2's "Schedule TDS1" (salary TDS). Sourced from Form 16 Part A.
 * (TDS2 — non-salary TDS, e.g. on FDs or rent — isn't sourced from any of
 * the documents this tool accepts, so it's out of scope here; the frontend
 * shows a note pointing the user to Form 26AS / AIS for that section.)
 */
public class ScheduleTDS {
    private List<CheatSheetLine> tds1Lines = new ArrayList<>();

    public List<CheatSheetLine> getTds1Lines() { return tds1Lines; }
    public void setTds1Lines(List<CheatSheetLine> tds1Lines) { this.tds1Lines = tds1Lines; }
}
