## MODIFIED Requirements

### Requirement: A webhook source is created empty
`POST /api/sources` with `type: "webhook"`, a name, an optional `rootSelector`, an optional `syncMode` and, with `incremental`, an optional `rowKey` and `skipRepeatedDeliveries`
(see `incremental-append-dedupe`) SHALL create a source with no rows, no
columns and no ingest token. `rootSelector`, when given, SHALL be 1 to 200 characters of non-empty dot-separated
segments holding no U+0000, no U+FFFF and no unpaired surrogate; anything else SHALL be `400` before anything is stored. Preview and pipeline runs of a source that has received
nothing SHALL read zero rows, not fail. `syncMode` SHALL be `replace` or `incremental` (anything else is `400`); a source without it is in
`replace` mode. After create, `syncMode`, `rowKey` and `skipRepeatedDeliveries` SHALL be the only editable parts of the config.

#### Scenario: Create, then read before any delivery
- **WHEN** a caller with `webhookSource` on creates a webhook source and previews it
- **THEN** create answers `201` with no token in the body, and preview answers `200` with zero rows

#### Scenario: Push sources refuse pull operations
- **WHEN** infer, test-connection or refresh is requested for the `webhook` kind
- **THEN** the answer is `400` with a fixed message saying the source is updated by the next delivery, and no request
  leaves the server

### Requirement: The owner sees the last verified delivery's result
The credential status SHALL say for a signed source whether a secret is stored and since when, and SHALL give the time and result of the
last verified delivery: stored, setup ping, or refused for its content or for capacity, with the fixed reason the sender got. A verified delivery refused by
the per-source limit (`429`) SHALL be shown on its own, with the time of a recent one, and SHALL stay visible after later deliveries are stored. A `503` caused by a
failing database need not be shown. Requests that were not verified SHALL leave no trace there. A verified delivery that
stored no rows because it was empty, in `incremental` mode, SHALL be shown as received with no rows, not as stored. One that
added nothing because its rows or its id were already known SHALL be shown as received with nothing new.

#### Scenario: Events lost to the limit
- **WHEN** a burst passes the per-source limit and a later delivery is stored
- **THEN** the status shows the stored delivery as the last result and also when a delivery was last refused by the limit

#### Scenario: A verified delivery that cannot be stored
- **WHEN** a verified delivery is refused because its row path does not match
- **THEN** the status shows it as refused with that reason and time, and the last stored delivery is still shown

### Requirement: The app guides the set-up of a signing service
The create form SHALL ask who sends the data: the user's own system, GitHub or Stripe. The page of a signed source SHALL show the
delivery URL with a copy action, the steps in the service's own words (for GitHub: content type `application/json`), the control to create or paste the secret and to
replace or remove it after a confirmation that says what stops working, and the last result. It SHALL show the stored rows,
the dropped count and the mode switch as for any webhook source. In `replace` mode it SHALL say that each delivery
replaces the rows, so only the newest event is kept, and the create form SHALL point an event stream to adding rows. In
`incremental` mode it SHALL say that deliveries add rows and, in the service's terms, what a GitHub redelivery or a Stripe
retry of a stored event does under the source's settings (added twice when neither is used). It SHALL say how to choose events, and that a
`401` in the service's log means the secret does not match, and, after a limit refusal in the last 7 days, what
happens to the refused events: GitHub does not send them again by itself, so how to redeliver them; Stripe tries again by itself. A secret SHALL live only in the open section, never in shared app
state, and a pasted one SHALL be cleared once saved. While the flag is off the page SHALL say so and offer only removal.

#### Scenario: Stripe set-up
- **WHEN** the owner creates a Stripe source, copies its URL, pastes the signing secret and saves
- **THEN** the field is empty, the page says a secret is stored, and a delivery signed with it is stored and shown as the last result

#### Scenario: GitHub set-up
- **WHEN** the owner creates a GitHub source and creates its secret
- **THEN** the secret is shown once with a copy action, and after leaving and returning only its state is shown
