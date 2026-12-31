## ADDED Requirements

### Requirement: Bounded checks for dashboard imports

The checks and the layout repair of an import SHALL do work in step with the number of panels and layout items (times a
logarithm). A layout check SHALL report every problem of a breakpoint up to a fixed number (1,000) and SHALL say when it
stopped there. An exported dashboard SHALL import with the same result as before this requirement.

#### Scenario: A normal export imports unchanged
- **WHEN** an exported dashboard with output, text and group panels and items at every breakpoint is imported
- **THEN** the response is `201` and the panels, group members and layout match the export, under new ids

#### Scenario: A large layout is checked in one ordered pass
- **WHEN** a breakpoint holds many thousands of items, valid or not
- **THEN** the check gives the same verdict as comparing every pair of items, and reports at most 1,000 problems
