## REMOVED Requirements

### Requirement: A completed propose_* tool call offers a hand-off into its existing review page

**Reason**: Dashboard and patch-set proposals are reviewed in the conversation (HEL-2043); the hand-off now applies to
pipeline and combined proposals only, until HEL-2156 moves those into the conversation too.

**Migration**: "Pipeline and combined proposals offer a hand-off" below, and `assistant-proposal-outcomes`.

## ADDED Requirements

### Requirement: Pipeline and combined proposals offer a hand-off

The active conversation panel SHALL offer a "Review proposal" action for the newest successful `propose_pipeline` or
`propose_combined` call in the transcript, placed after the turn that made the call, navigating to that proposal
type's review page and passing the parsed proposal via router state. A successful `propose_dashboard` or
`propose_patch_set` call SHALL NOT offer a hand-off: it is reviewed in the conversation (see
`assistant-proposal-outcomes`). An older proposal of any kind SHALL offer no action.

#### Scenario: A successful propose_pipeline result offers a working review hand-off

- **WHEN** the newest proposal in a transcript is a successful `propose_pipeline` call
- **THEN** a "Review proposal" action is shown after that turn, and activating it navigates to the pipeline proposal
  review page with the parsed `PipelineProposal` in router state

#### Scenario: A successful propose_combined result offers a working review hand-off

- **WHEN** the newest proposal in a transcript is a successful `propose_combined` call
- **THEN** a "Review proposal" action is shown after that turn, and activating it navigates to the combined proposal
  review page with the parsed `CombinedProposal` in router state

#### Scenario: A dashboard proposal offers no hand-off

- **WHEN** the newest proposal in a transcript is a successful `propose_dashboard` call
- **THEN** no navigation to `/proposals/review` is offered; the proposal card is shown instead
