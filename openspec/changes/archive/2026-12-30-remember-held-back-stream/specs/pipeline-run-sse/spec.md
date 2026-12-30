## MODIFIED Requirements

### Requirement: A run that was only adopted is still announced by its event
A run that a dashboard adopted as its starting point without telling its listeners SHALL be announced when that run's own
terminal event arrives afterwards. A run that was announced SHALL NOT be announced again because the latest-run record names it, with one
exception: without a stream no event can say that a run's rows are stored, so a succeeded run that was announced from the record SHALL be announced once more
when the next latest-run read still names it as the newest succeeded one.

#### Scenario: The event of an adopted run arrives later
- **WHEN** the first latest-run read names a succeeded run whose event has not been published yet, and the event then arrives
- **THEN** the listeners are told once

#### Scenario: Two runs end close together
- **WHEN** run B and then run A are announced from the stream, and the next latest-run read names B
- **THEN** B is not announced again

#### Scenario: Rows are stored late and there is no stream
- **WHEN** the page has no stream, finds a succeeded run whose rows are still being stored, and announces it
- **THEN** the cards are refreshed once more at the next latest-run read, and not again after that
