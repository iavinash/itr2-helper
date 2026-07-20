package com.itrhelper.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The full response returned to the frontend after processing all
 * uploaded documents, and the object handed to PdfExportService /
 * ExcelExportService to produce the downloadable helper sheet.
 *
 * One instance of this = one complete ITR-2 cheat sheet for one FY.
 */
public class ItrCheatSheet {

    private String assessmentYear;         // e.g. "2025-26"
    private Instant generatedAt = Instant.now();

    private ScheduleSalary scheduleSalary = new ScheduleSalary();
    private ScheduleCG scheduleCG = new ScheduleCG();
    private ScheduleFA scheduleFA = new ScheduleFA();
    private ScheduleAL scheduleAL = new ScheduleAL();
    private ScheduleTDS scheduleTDS = new ScheduleTDS();

    /** Non-fatal issues collected across all parsers, e.g. "Couldn't detect FMV as on 31-Jan-2018 for INE123A01011 — entered as 0, please verify." Shown as warnings banner on the dashboard. */
    private List<String> warnings = new ArrayList<>();

    public String getAssessmentYear() { return assessmentYear; }
    public void setAssessmentYear(String assessmentYear) { this.assessmentYear = assessmentYear; }
    public Instant getGeneratedAt() { return generatedAt; }
    public void setGeneratedAt(Instant generatedAt) { this.generatedAt = generatedAt; }
    public ScheduleSalary getScheduleSalary() { return scheduleSalary; }
    public void setScheduleSalary(ScheduleSalary scheduleSalary) { this.scheduleSalary = scheduleSalary; }
    public ScheduleCG getScheduleCG() { return scheduleCG; }
    public void setScheduleCG(ScheduleCG scheduleCG) { this.scheduleCG = scheduleCG; }
    public ScheduleFA getScheduleFA() { return scheduleFA; }
    public void setScheduleFA(ScheduleFA scheduleFA) { this.scheduleFA = scheduleFA; }
    public ScheduleAL getScheduleAL() { return scheduleAL; }
    public void setScheduleAL(ScheduleAL scheduleAL) { this.scheduleAL = scheduleAL; }
    public ScheduleTDS getScheduleTDS() { return scheduleTDS; }
    public void setScheduleTDS(ScheduleTDS scheduleTDS) { this.scheduleTDS = scheduleTDS; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }
}
