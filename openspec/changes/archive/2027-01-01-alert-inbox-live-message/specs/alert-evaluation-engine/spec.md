## ADDED Requirements

### Requirement: Newly fired alerts are reported to delivery without waiting

After a newly fired event is stored, the engine SHALL report it once to the delivery dispatcher with the event, its
rule and the time of this firing, and SHALL NOT wait for any channel. A re-fire of an active event and a resolve SHALL
NOT be reported. The dispatcher SHALL run each registered channel independently, try a failing one up to 3 times, and
then log the failure. Adding a channel SHALL require no change to the engine.

#### Scenario: A channel hangs or fails

- **WHEN** a registered channel never completes, throws, or always fails
- **THEN** `evaluateForOutput` completes as if it were not there, the other channels still get the alert, and a
  failing one is logged after its third attempt

#### Scenario: Re-fire

- **WHEN** a rule breaches twice in a row
- **THEN** the dispatcher is told once
