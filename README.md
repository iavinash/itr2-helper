# ITR-2 Helper — Filing Cheat Sheet Generator

A self-contained tool that reads Form 16, Zerodha/ICICI Direct capital gains
statements, and an RSU/ESOP holdings statement, and produces a section-by-
section cheat sheet telling you exactly what to type into each field of the
official ITR-2 e-filing utility — plus PDF/Excel exports of the same.

**This tool does not file your return, does not talk to the Income Tax
portal, and is not a substitute for a CA.** It's a reference sheet you keep
open next to the official utility while you fill it in by hand.

---
## 1. Architecture overview

```
 ┌─────────────────────┐        multipart/form-data         ┌──────────────────────────┐
 │  index.html (SPA)   │  ───────────────────────────────►  │  FilingController        │
 │  vanilla JS + fetch  │                                     │  (Spring Boot REST)      │
 │  Tailwind (CDN)      │  ◄───────────────────────────────  │  /api/generate           │
 └─────────────────────┘        JSON (ItrCheatSheet)          │  /api/export/pdf         │
                                                               │  /api/export/excel       │
                                                               └────────────┬─────────────┘
                                                                            │
                                                                  ┌─────────▼─────────┐
                                                                  │ CheatSheetService  │  ← all tax-schedule
                                                                  │ (mapping engine)   │    mapping logic lives
                                                                  └─────────┬──────────┘    ONLY here
