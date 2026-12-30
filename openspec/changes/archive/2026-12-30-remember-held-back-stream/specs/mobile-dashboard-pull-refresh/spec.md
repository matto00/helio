## ADDED Requirements

### Requirement: The refresh button stays the same control while the line's text arrives
The "Refresh dashboard" button SHALL stay the same element when the line beside it changes from empty to its refresh text and back, so keyboard
focus on it and a press in progress are not lost.

#### Scenario: Focus before the text arrives
- **WHEN** the button has keyboard focus and the "refreshed ..." text then arrives
- **THEN** the button still has focus, and Enter refreshes each output-bound panel once
