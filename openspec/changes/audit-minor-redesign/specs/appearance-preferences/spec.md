## MODIFIED Requirements

### Requirement: Appearance settings section
Settings SHALL show an Appearance section, introduced by the line "Make Helio yours. Changes apply instantly and
follow you across devices.", with, in order: Accent (the existing presets, unchanged behaviour), Mode (the existing
light/dark toggle, unchanged behaviour), Type style (Sans + mono, Mono, Serif headings; each option previews its heading face), Density (Comfortable, Compact),
Motion (Full, Subtle, Off) with the note "Defaults to your system's reduce-motion setting", Canvas (Dots, Plain, Tonal, Grain; each option previews what it paints, and Plain is the default; see canvas-style-preference), and a non-interactive Theme
row marked "Later". Each control SHALL be keyboard-operable with one selected option exposed to assistive technology,
and the current effective value SHALL be shown as selected. Selecting an option SHALL apply immediately, with no
reload, and save it to the user's preferences.

#### Scenario: Selecting a type style applies without reload
- **WHEN** the user selects "Serif headings"
- **THEN** page titles and other headings render in the serif heading face immediately, without a page reload, and the
  choice is saved

#### Scenario: Effective motion shown when nothing saved
- **WHEN** a user with no saved motion choice opens Appearance with OS reduce-motion on
- **THEN** "Off" is shown as selected

#### Scenario: Theme placeholder is inert
- **WHEN** the user views the Theme row
- **THEN** it is marked "Later" and offers no selectable control
