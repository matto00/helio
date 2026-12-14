# state-surface-contrast-guard Specification

## Purpose
Defines the mechanical guarantee that an interactive state's background differs measurably from the surface it renders on, in every theme — the contrast rule and its threshold, the requirement that the checked population be derived from the rendered application rather than hand-listed, and the guard's own continuously-demonstrated failability.

## Requirements

### Requirement: A state background must differ measurably from its parent surface in every theme
A check SHALL fail when an interactive state background (hover, active, selected, or focus) does not differ from the surface it renders on by at least a defined contrast threshold, evaluated independently for **every** theme the stylesheet set defines. Inequality of token names or of resolved values SHALL NOT satisfy this requirement: two distinct values that are perceptually indistinguishable SHALL fail. The failure output SHALL name the offending state, the parent surface, the theme, and the measured value.

This class fails open at runtime — the state renders, tracks correctly, and reports correct computed styles while conveying nothing to the user — so no test of behavior and no comparison of token names can detect it.

#### Scenario: A state identical to its parent surface fails
- **WHEN** a state background resolves to the same value as the surface it renders on in some theme
- **THEN** the check fails and names that state, that surface, and that theme

#### Scenario: A state distinct from but indistinguishable from its parent surface fails
- **WHEN** a state background resolves to a value different from its parent surface but below the contrast threshold in some theme
- **THEN** the check fails, and the difference in values alone does not exempt it

#### Scenario: A state with real contrast against its parent surface passes
- **WHEN** a state background differs from its parent surface by at least the threshold in every theme
- **THEN** the check passes

#### Scenario: A state passing in one theme and failing in another fails
- **WHEN** a state clears the threshold in one theme but not in another
- **THEN** the check fails and names the theme in which it failed

### Requirement: The checked population must be derived from the rendered application
The set of state/surface pairs the check evaluates SHALL be derived by inspecting the **rendered application** — enumerating interactive elements from the rendered document and resolving each one's parent surface from the rendered ancestry — and SHALL NOT be read from a hand-maintained inventory of components or files. A population curated by hand offers no guarantee about anything absent from the list and cannot detect a newly added component at all.

Derivation from the rendered application rather than from stylesheet text is required, not incidental: the surface a state composites against is frequently supplied by an ancestor rather than by the element's own rule, and that relationship is established by the cascade and the document structure, neither of which exists in the stylesheet text alone.

The check's coverage SHALL be reported with its results, and the reported scope SHALL name the parts of the application that were visited, so that the coverage claim is legible rather than implied. A state on a part of the application the check does not visit is outside the reported scope and SHALL NOT be described as checked.

#### Scenario: A newly added state is checked without any inventory being edited
- **WHEN** a visited part of the application gains a new interactive state background and no inventory file is updated
- **THEN** that new state is included in the checked population

#### Scenario: A state whose surface comes from an ancestor is checked against that ancestor
- **WHEN** an element's own background is absent or not fully opaque
- **THEN** its parent surface is resolved from the rendered ancestry, and the state is evaluated against the surface it actually composites against

#### Scenario: Coverage scope is reported alongside the result
- **WHEN** the check reports a result
- **THEN** it reports which parts of the application were visited and how many states were evaluated

#### Scenario: The threshold is justified against measured values
- **WHEN** the threshold is defined
- **THEN** it separates the known-broken pairs from the known-good remediation, and that separation is recorded

### Requirement: A state background is evaluated on the colour that is actually painted
Where a state background or any resolved parent surface is not fully opaque, the check SHALL composite it over its backdrop and evaluate the contrast between the resulting **opaque** colours. A partially transparent ancestor SHALL contribute to the backdrop rather than terminating the search for one.

A computed background colour carries its own alpha. Comparing a translucent state against a surface as though it were opaque overstates the difference between them, so a state that is in fact indistinguishable can pass — a silent false pass, in the direction that hides the defect.

#### Scenario: A translucent state is evaluated on its composited value
- **WHEN** a state background is not fully opaque
- **THEN** the check evaluates the colour resulting from compositing it over its backdrop, not its declared value

#### Scenario: A translucent state that is indistinguishable once composited fails
- **WHEN** a translucent state would clear the threshold if compared uncomposited, but falls below it once composited over its backdrop
- **THEN** the check fails

### Requirement: The guard's failability is demonstrated continuously
A self-test SHALL accompany the check and SHALL re-prove on every run that the check goes red for the broken condition, by driving known-broken pairs — including the real values this defect was found at — through it. Each case SHALL assert on the **pair named in the check's output**, never on exit code or error count alone, so that a check pointed at an unrelated corpus cannot appear to pass its own self-test.

A guard proven failable once, by hand at review time, can silently stop being failable through a later refactor.

#### Scenario: The self-test proves the real broken values go red
- **WHEN** the self-test runs
- **THEN** it drives the real broken pairs through the check and asserts the check names them

#### Scenario: A guard that stopped detecting the class fails its own self-test
- **WHEN** the check is altered so that it no longer reports a known-broken pair
- **THEN** the self-test fails

### Requirement: A state that conveys nothing is detected
The check SHALL compare each interactive element before and during its state and SHALL fail when the element's appearance does not change at all. Where the element conveys its state by a means other than its background — a border, an outline, or a shadow — the check SHALL report the state without failing, because choosing between those means is a design decision rather than a defect.

The absence of any state expression is the form of this defect that leaves no trace to search for: a component that conveys nothing looks, in its source, exactly like a component that was never meant to convey anything.

#### Scenario: An element with no state expression fails
- **WHEN** an interactive element's appearance is unchanged during its state
- **THEN** the check fails and names that element

#### Scenario: An element expressing state without a background change is reported, not failed
- **WHEN** an interactive element's background is unchanged during its state but its border, outline, or shadow changes
- **THEN** the check reports the state and does not fail

### Requirement: The guard measures the redesign's narrow layouts
The state-surface contrast guard SHALL measure hover and focus states at viewport widths of 1440, 1100, 768 and
390 px, plus the compact-spine width defined by "The guard measures the pipeline detail's compact spine layout" and
the mid width defined by "The guard measures the pipeline detail's mid-width disclosure layout", in both themes, on
the routes whose rendered layout differs at those widths (at 1100 px the home and connectors pages; at 768 and 390 px
the pipeline detail, dashboards, home and connectors pages; at the compact-spine width and at the mid width the
pipeline detail page), including the chrome that renders only at those widths (phone command bar, phone section
title, phone section links, dashboard chip row, bottom navigation tabs). The only hover exemption at narrow widths is
the glass bottom-navigation tab, whose hover design is deferred to a follow-up; its focus state SHALL still be
measured. An element is stamped only once it is visible and enabled, so a cell SHALL wait for its route's
asynchronously enabled controls before stamping.

Narrow-width measurement SHALL use a hover-capable pointer, because hover styles are only applied where the primary
pointer can hover; layouts SHALL be selected by viewport width. Every visible, enabled interactive element in a
narrow cell's rendered document SHALL be covered by one of that cell's views, or the cell SHALL fail naming the
uncovered element.

#### Scenario: A reintroduced invisible hover on the spine card fails at narrow widths
- **WHEN** the spine card's source-sample refresh button hover is reverted to the shared ghost hover that measured
  1.03:1 against the card in dark theme
- **THEN** the guard fails at 768 px and at 390 px, naming that button and its ratio

#### Scenario: A phone-only control with an invisible hover fails at 390
- **WHEN** a control that renders only in the phone shell, and has a hover rule, has its hover background set equal
  to its backdrop
- **THEN** the guard fails at 390 px, naming that control

#### Scenario: Phone-only controls show a hover a mouse user can see
- **WHEN** a hover-capable pointer hovers any control that renders only at 768 or 390 px other than a bottom
  navigation tab (including an active or inactive dashboard chip or phone section link, and the phone section title),
  in either theme
- **THEN** its hover background differs from its backdrop by at least the guard's threshold

#### Scenario: The unmutated application passes at every width
- **WHEN** the guard runs against the application as merged
- **THEN** every narrow-width cell passes in both themes

#### Scenario: An uncovered narrow-only control fails loudly
- **WHEN** a narrow cell's rendered document contains a visible interactive element that none of its views covers
- **THEN** the cell fails, naming the element

### Requirement: The guard seeds a connector wherever it measures /connectors

Every guard cell that measures the `/connectors` route, at every width the guard covers (1440, 1100, 768 and 390 px) and in both themes, SHALL seed at least one connector for its user before probing, and SHALL wait until that connector's row has rendered, so the connector row and its row actions are part of the measured population. Seeding SHALL make no request to any external host.

#### Scenario: A seeded connector's controls are sampled

- **WHEN** the guard measures `/connectors` at any covered width in either theme
- **THEN** the connector's table row and its actions-menu trigger are among the sampled controls, and at widths where the standalone "Test connection" button is mounted it is sampled too

#### Scenario: Seeding stays offline

- **WHEN** the guard seeds the connector
- **THEN** the connector uses no credential and a base URL that never resolves, and no connection test or fetch is issued

### Requirement: The 1440 pipeline-detail cell measures the spine card's sample-refresh control
The state-surface contrast guard's 1440 px pipeline-detail cell SHALL wait until the spine card's source-sample
refresh button is visible and enabled before it records the cell's interactive elements, and SHALL fail, naming the
button, if that button was not among the elements whose hover and focus states the cell measured.

#### Scenario: A reintroduced invisible hover on the spine card fails at 1440
- **WHEN** the spine card's source-sample refresh button hover is reverted to the shared ghost hover that measured
  1.03:1 against the card in dark theme
- **THEN** the 1440 px pipeline-detail cell fails in dark theme, naming that button and its ratio

#### Scenario: The unmutated application passes at 1440
- **WHEN** the guard runs against the application as merged
- **THEN** the 1440 px pipeline-detail cell passes in both themes, having measured the refresh button

#### Scenario: A refresh button that was not measured fails loudly
- **WHEN** the 1440 px pipeline-detail cell finishes without the refresh button among its measured elements
- **THEN** the cell fails, naming the button

### Requirement: Each narrow part of the guard selects its widths by value
A narrow-width part of the state-surface contrast guard SHALL select the widths it covers by width value, and SHALL
fail if a width it names is not in the guard's width matrix.

#### Scenario: A named width missing from the matrix fails
- **WHEN** a narrow part names a width that is not in the guard's width matrix
- **THEN** listing or running that part fails, naming the width

#### Scenario: Reordering the width matrix does not change a part's coverage
- **WHEN** the guard's narrow width matrix is reordered
- **THEN** each narrow part file still runs exactly the widths it names

### Requirement: A state is evaluated against the backdrop painted while that state is applied
For a hover state, the check SHALL resolve an element's backdrop while the pointer is over the element, so that every
ancestor that is hovered whenever the element is hovered (a row or card with its own hover background) contributes its
hovered appearance to the backdrop. The check SHALL NOT evaluate a hover state against a backdrop read while the
element and its ancestors were at rest. A focus state SHALL be evaluated against a backdrop read at the same point,
while focus is applied, with ancestors in whatever state the focus forcing produces; ancestor `:focus-within` styling is
not measured.

A hovered element always sits inside its hovered ancestors. Comparing its hover against the resting ancestor measures
a surface the user never sees at that moment, so a hover identical to its hovered row passes although it is invisible.

#### Scenario: A hover identical to its hovered row fails
- **WHEN** an element's hover background equals the hover background of an ancestor row that is hovered whenever the
  element is hovered
- **THEN** the check fails and names that element

#### Scenario: A hover that differs from its hovered row still passes
- **WHEN** an element's hover background differs from its hovered ancestor's background by at least the threshold
- **THEN** the check passes that element

#### Scenario: The hovered-ancestor case is proven failable on every run
- **WHEN** the check is altered to read the backdrop with the element and its ancestors at rest
- **THEN** an automated fixture test that runs in CI fails, naming the element whose hover matches its hovered row

### Requirement: The guard measures the pipeline detail's compact spine layout
The state-surface contrast guard SHALL measure hover and focus states on the pipeline detail page at one desktop
viewport width at which the steps column renders its compact row layout, in both themes, with a hover-capable
pointer. The width SHALL lie inside a measured interval of desktop viewport widths (above the phone-shell breakpoint)
that render the compact layout, with margin from both ends of that interval and from the width at which the page
switches to its three-column layout. The cell SHALL fail if the compact row layout did not apply, naming the steps
column's content-box width, and SHALL fail if the menu trigger of a spine row that is not selected was not among the
elements it measured. The cell SHALL load the page by waiting on the application's boot signal, not a fixed delay.

#### Scenario: A reintroduced invisible hover on the compact row menu trigger fails
- **WHEN** the hover background of the menu trigger on an unselected compact spine row is reverted to the raised
  surface it hovers over (the state before HEL-2099)
- **THEN** the compact-spine cell fails in at least one theme, naming that trigger and its ratio

#### Scenario: An invisible hover on the collapsed Output disclosure toggle fails
- **WHEN** the pipeline detail's collapsed Output disclosure toggle has its hover background set equal to its backdrop
- **THEN** the compact-spine cell fails in at least one theme, naming that toggle

#### Scenario: The Output disclosure toggle shows a hover a mouse user can see
- **WHEN** a hover-capable pointer hovers the collapsed Output disclosure toggle at the compact-spine width, in either
  theme
- **THEN** its hover background differs from its backdrop by at least the guard's threshold

#### Scenario: The unmutated application passes the compact-spine cell
- **WHEN** the guard runs against the application as merged
- **THEN** the compact-spine cell passes in both themes

#### Scenario: A layout change that leaves the compact range fails loudly
- **WHEN** the pipeline detail at the cell's width renders its steps column in the regular (non-compact) row layout
- **THEN** the compact-spine cell fails, naming the steps column's content-box width

### Requirement: The guard measures the pipeline detail's mid-width disclosure layout
The state-surface contrast guard SHALL measure hover and focus states on the pipeline detail page at one desktop
viewport width at which the steps column renders its regular (non-compact) row layout AND the live Output renders as
a disclosure (`data-live-layout="disclosure"`, below the three-column layout), in both themes, with a hover-capable
pointer. The width SHALL lie inside a measured interval of desktop viewport widths with that layout, with margin from
both ends of the interval. The cell SHALL fail if that layout did not apply, naming the steps column's content-box
width and the live layout value, and SHALL fail if the Output disclosure toggle was not among the elements it
measured. The cell SHALL load the page by waiting on the application's boot signal, not a fixed delay. After
measuring the page as loaded (Output disclosure collapsed), the cell SHALL open the Output disclosure and measure the
opened Output section as a further pass in which every interactive element of that section is covered, and SHALL fail
if the disclosure's output-pane resize handle was not among the elements measured in that pass. The cell SHALL also
fail, naming the element counts, if opening the disclosure changed the interactive elements outside that section, so
that the section-scoped pass can never silently miss a control.

#### Scenario: An invisible hover on a control that renders only while the disclosure is open fails
- **WHEN** the disclosure output-pane resize handle's hover is set so it paints its backdrop
- **THEN** the mid-width cell fails in at least one theme in its open-disclosure pass, naming that handle

#### Scenario: An invisible hover on the Output disclosure toggle fails at the mid width
- **WHEN** the `.live-output__toggle` hover rule is removed, so its hover paints no background over its backdrop
- **THEN** the mid-width cell fails in at least one theme, naming that toggle

#### Scenario: The unmutated application passes the mid-width cell
- **WHEN** the guard runs against the application as merged
- **THEN** the mid-width cell passes in both themes

#### Scenario: A layout change that leaves the mid-width band fails loudly
- **WHEN** the pipeline detail at the cell's width renders the compact spine rows or the three-column layout
- **THEN** the mid-width cell fails, naming the steps column's content-box width and the live layout value
