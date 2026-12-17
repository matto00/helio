## ADDED Requirements

### Requirement: A reference label at the axis maximum is fully visible
A reference line whose value is the value axis maximum SHALL show its full label inside the canvas, at every panel height, in
compact and normal charts, with and without a legend. A labelled band reaching the axis maximum SHALL show its full label inside the band
wherever band labels are drawn (not in compact charts). Reserving this room SHALL NOT change the value axis range, except on a compact canvas
too short for the default number of value labels, where fewer value labels are drawn so that none overprint.

#### Scenario: Goal line at the axis maximum
- **WHEN** a line chart whose axis tops out at 400 draws a line at 400 labelled "Goal" with no legend shown
- **THEN** the whole label is drawn above the line inside the canvas

#### Scenario: Compact chart
- **WHEN** the same chart renders in a 4-row panel or the mobile panel stack
- **THEN** the whole label is drawn inside the canvas and the value labels do not overprint

#### Scenario: Default 4-row panel keeps its axis range
- **WHEN** a chart with a reference line renders on a 154 px tall canvas
- **THEN** its value axis range is the same as without the reserved room

#### Scenario: Band at the axis maximum
- **WHEN** a band from 350 to 400 is labelled on that chart at 5 rows
- **THEN** its whole label is drawn inside the band
