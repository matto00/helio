# ai-disclosure Specification

## Purpose
Tells users, in one shared wording, that they are talking to an AI and that its output is AI-generated, on every
surface where Helio shows model output.

## Requirements

### Requirement: Conversations open with a plain AI disclosure

Every conversation surface (the assistant in the Ctrl+J drawer and on the chat page, and "Refine with AI") SHALL show
one plain sentence stating that the user is talking to an AI and that its replies are AI-generated. The sentence SHALL
be visible text at the start of the conversation (no hover, tooltip, modal or consent step), SHALL be in the
accessibility tree as ordinary text, and SHALL appear once per conversation, never once per message.

#### Scenario: A new, empty assistant conversation discloses before the first message

- **WHEN** a user opens the assistant with no conversation selected or with a new conversation
- **THEN** the disclosure sentence is visible above the composer without hovering
- **AND** a screen reader can read it as text

#### Scenario: An existing assistant conversation discloses once at its start

- **WHEN** a user opens a conversation that has several messages
- **THEN** the disclosure sentence appears exactly once, before the first message

#### Scenario: Refine with AI discloses at the top of the dialog

- **WHEN** a user opens "Refine with AI" on a dashboard
- **THEN** the disclosure sentence is visible in the dialog before any reply
- **AND** it appears exactly once however many turns the thread has

### Requirement: AI output elsewhere carries a short AI-generated label

Panel answers from "Ask about this panel" and rendered insight panels (in the app and on the public share viewer,
where the label is part of the render) SHALL show the short text "AI-generated". The AI pipeline step editors SHALL
show the sentence "Each row's result is AI-generated." All of this copy SHALL come from the same shared component
module as the conversation sentence. States that show no model output (an insight not yet rendered, an error) SHALL
NOT show the label.

#### Scenario: An insight panel on the public share viewer is labelled

- **WHEN** a viewer opens a public share link whose dashboard has a rendered insight panel
- **THEN** the insight shows the visible text "AI-generated"

#### Scenario: An AI pipeline step editor says its results are AI-generated

- **WHEN** a user opens the configuration of an "Analyze with AI" or "Generate text" step
- **THEN** the step's hint shows "Each row's result is AI-generated." once

#### Scenario: A panel answer is labelled

- **WHEN** "Ask about this panel" returns an answer
- **THEN** the answer card shows the visible text "AI-generated"
