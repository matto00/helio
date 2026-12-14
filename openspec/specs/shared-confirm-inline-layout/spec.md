# shared-confirm-inline-layout Specification

## Purpose
Defines how the shared inline confirm row lays out its optional prompt and its two buttons when its container is too
narrow to fit them on one line, so button labels stay readable on phones and in narrow panels.

## Requirements

### Requirement: Confirm row button labels never break inside a label

The shared inline confirm row SHALL render each button label on a single line at every container width at which the
label itself fits, including a 390 px wide viewport, in both the light and dark themes. When the prompt text and both
buttons do not fit on one line, the buttons SHALL move together onto their own line below the prompt rather than any
label breaking across lines. The row SHALL NOT overflow its container sideways.

#### Scenario: Source settings confirm row at 390 px

- **WHEN** a user at a 390 px wide viewport edits a re-reading field of a REST or SQL source in the source detail panel
  and presses "Save settings", so the confirm row shows "Save and re-read" and "Back to editing"
- **THEN** each of the two button labels occupies exactly one line of text
- **AND** the page does not scroll sideways (the document's scroll width does not exceed its client width)

#### Scenario: Prompt and buttons that do not fit on one line

- **WHEN** a confirm row with a prompt text is rendered in a container narrower than the prompt plus both buttons
- **THEN** both buttons are placed together on a line below the prompt, each label on one line

#### Scenario: Desktop width is unchanged where everything fits

- **WHEN** a confirm row is rendered at desktop width in a container wide enough for the prompt and both buttons
- **THEN** the prompt and both buttons stay on one line, at the same row height as before this change
