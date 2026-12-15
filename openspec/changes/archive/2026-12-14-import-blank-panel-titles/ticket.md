# HEL-2134: Dashboard import keeps blank panel titles that create and PATCH refuse

## Description

Found while delivering HEL-2053. `POST /api/dashboards/import` stores a panel with a blank title, although creating or
renaming a panel refuses one. Labels built from a panel's title then come out blank or odd: the panel actions button is
named " panel actions". HEL-2053 gave the ask title a fallback ("Ask about this panel"), but other labels have none.

## Acceptance criteria

- Import applies the same title rule as create and PATCH. Decide in design whether it refuses the import (400 naming
  the panel) or gives the panel a default title, and record why. Existing stored blank titles still render sensibly.
- Labels built from a panel title (actions button and any others found by a sweep) never come out blank.
- A backend test imports a blank-titled panel and a frontend test renders one, each red on current code.

## Premise note (orchestrator, Setup step 2)

Verdict minor-staleness: `POST /api/panels` does not refuse a blank title; it trims and defaults it to
`"Untitled Panel"` (`RequestValidation.normalizePanelTitle`). `PATCH /api/panels/:id` refuses a blank title with
`400 "title must not be blank"`. Import passes `entry.title` through untouched (no trim, no default, no refusal).
