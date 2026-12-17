# form-panel-submit Specification

## Purpose
Defines how a `form` panel's input becomes one appended dataset row: the panel-scoped submit API, the server-side
enforcement of the form's own rules and of the dataset's declared schema, the error shape a client can act on, and
the panel's submit-time behaviour — its states, preserved input on rejection, and assistive-technology announcements.

## Requirements

### Requirement: A configured form panel exposes a submit affordance

A `form` panel with at least one field SHALL render one submit button, labelled with the config's `submit.label` or
"Submit" when none is configured, reachable by keyboard after the last field. Pressing Enter inside a single-line
text-entry control SHALL submit the form; Enter inside a multi-line control SHALL insert a line break and SHALL NOT
submit. While a submit is in flight the button SHALL be disabled and SHALL indicate that state, so a second activation
cannot start a second write.

#### Scenario: Default label
- **WHEN** a form panel's config has no `submit.label`
- **THEN** the submit button's accessible name is "Submit"

#### Scenario: Enter in a single-line field submits
- **WHEN** the user presses Enter inside a `text` field of a valid form
- **THEN** one submit request is sent

#### Scenario: No double submit
- **WHEN** the submit button is activated twice while the first request is still pending
- **THEN** only one request is sent

### Requirement: Submit-time client validation blocks a request the declared schema would reject

On submit, every editable configured field SHALL be validated against the form's rules and the dataset's declared
schema — a required field left empty, or a non-empty value that is not a valid value of the declared type — before
any request is sent. A `file` field is editable: it is validated as required/optional exactly like any other field
(a chosen file counts as a supplied value; none counts as empty), plus the file's extension and size are checked
against the uploads backend's configured limits before any request is sent. When any field fails, no request SHALL be
sent, every failing editable field SHALL be marked invalid with its error as its computed accessible description,
focus SHALL move to the first such control, and the failure SHALL be announced to assistive technology. A field the
form renders non-editable (a field surfaced as inconsistent with the dataset or with its own configuration) SHALL
never be sent: when it is optional and holds no value it is skipped; when it is required, or when it holds a value
that therefore cannot be sent, the submit SHALL be blocked before any request with an announced form-level summary
naming the field and why, with no control marked invalid on its account; focus follows the editable-field rule above
and remains on the submit button when no editable field failed — a held value is never silently discarded. Client
validation is a convenience; the server enforces the same rules independently.

#### Scenario: Empty required field is caught before sending
- **WHEN** the user submits with a required field empty
- **THEN** no request is sent, that control is marked invalid with the error as its description, and it receives focus

#### Scenario: Text typed into a numeric field is caught before sending
- **WHEN** a `text` control bound to an integer field holds "abc" and the user submits
- **THEN** no request is sent and the control's description says a whole number is required

#### Scenario: A select value outside the configured options is caught, never dropped
- **WHEN** a `select` control holds a value that no longer matches any configured option and the user submits
- **THEN** no request is sent and the control's description says it must be one of the configured options

#### Scenario: A required file field left empty is caught before sending
- **WHEN** a required `file` field holds no chosen file and the user submits
- **THEN** no request is sent, the control is marked invalid with the error as its description, and it receives focus

#### Scenario: An oversized or disallowed file is caught before sending
- **WHEN** the user chooses a file exceeding the configured size limit, or with a disallowed extension
- **THEN** no request is sent and the control's description states the reason

#### Scenario: A required non-editable field blocks submit with an announced summary
- **WHEN** the form has a required field the dataset no longer declares and the user submits
- **THEN** no request is sent, no control is marked invalid, the assertive region names the field and why it cannot
  be entered, and the submit button remains the focused element

#### Scenario: An optional non-editable field holding no value is skipped
- **WHEN** the form has an optional field the dataset no longer declares, it holds no value, and every editable
  field is valid
- **THEN** the request is sent without that field and the row is appended

#### Scenario: A stale value in a select whose options became unusable blocks submit, never dropped
- **WHEN** the dataset's field type changed while the panel was open so the `select`'s configured options are no
  longer valid values, the control still holds the previously chosen value, and the user submits
- **THEN** no request is sent, the assertive region names the field and says its value cannot be sent, no control is
  marked invalid, and the submit button remains the focused element

### Requirement: A submit appends exactly one row to the panel's bound source through a panel-scoped API

The system SHALL expose `POST /api/panels/:id/submit` accepting `{"values": {"<sourceField>": <value>}}`, plus an
optional `submitKey` (see "A keyed JSON submit appends at most one row per key"), for a `form` panel. A successful
submit that appends SHALL append exactly one row to the source the panel is bound to and SHALL respond
`201 Created` with that row's identity: `id` and `updatedAt` always, and `seq` only when the submitter is the form's
owner (a non-owner submitter's response carries no `seq` key). A keyed submit replayed under that requirement SHALL
append nothing and respond `200 OK` with the same body shape. The write target SHALL be the panel's persisted
binding only: the request SHALL NOT be able to name a source, and a request body carrying any key other than
`values` and `submitKey` SHALL be rejected with `400`. Fields the form does not configure SHALL be written as absent,
so the dataset's declared default (or declared requirement) applies.

#### Scenario: One row lands on the bound source only
- **WHEN** a valid submit is made for a panel bound to source A while source B also exists
- **THEN** source A has exactly one more row and source B is unchanged

#### Scenario: A request cannot redirect the write
- **WHEN** the request body is `{"values": {...}, "dataSourceId": "<other source>"}`
- **THEN** the response is `400` and no source is modified

#### Scenario: Unconfigured declared field takes its default
- **WHEN** the dataset declares `status` with a default and the form has no `status` field
- **THEN** the appended row holds the declared default for `status`

#### Scenario: A non-owner submitter gets no seq
- **WHEN** a dashboard editor who is not the form's owner submits successfully
- **THEN** the `201` response's row carries `id` and `updatedAt` and no `seq` key

#### Scenario: The form owner still gets seq
- **WHEN** the form's owner submits successfully
- **THEN** the `201` response's row carries `id`, `seq` and `updatedAt`

### Requirement: The server enforces the form's rules and the declared schema, writing nothing on rejection

The submit API SHALL validate the submitted values, independently of any client, against both the form's own rules
and the dataset's declared schema. For a configured non-file field, an empty or whitespace-only string SHALL be
treated as not supplied, never stored. A configured, declared field that is required — by the form's `required:
true` or by the dataset's declaration — that is missing, null, blank, or (for a `file` field) has no file attached
SHALL be rejected with reason `required`, and SHALL NOT be satisfied by the dataset's declared default. A `select`
value that is not one of the field's configured options SHALL be rejected; when the field's `options` is not a
non-empty list, any supplied value for it SHALL be rejected rather than the check skipped. A configured field the
dataset no longer declares SHALL be rejected as undeclared when a value is supplied for it or the form marks it
`required: true`; when it is optional and no value is supplied it SHALL be ignored. A `file` field's attached file
SHALL be rejected when its extension is not in the uploads backend's allowed set or its size exceeds the configured
maximum, with reason `invalid`. A key that is not one of the form's fields, a value whose type does not match the
field's declared type, an unconfigured declared-required field that has no default, and the source's row-count bound
SHALL each be rejected. Any failure SHALL reject the whole submit with `400`, SHALL persist nothing — no row written
and no file stored — and SHALL report every field-level failure as `fieldErrors: [{"field", "reason"}]` alongside a
human-readable `message`.

#### Scenario: Form-tightened requirement is enforced without the client
- **WHEN** the dataset declares `note` optional, the form marks `note` `required: true`, and a request omits `note`
- **THEN** the response is `400` with a field error for `note` with reason `required`, and the row count is unchanged

#### Scenario: Blank string does not satisfy a form-tightened requirement
- **WHEN** the form marks `note` `required: true` and a request sends `"note": "   "` directly to the API
- **THEN** the response is `400` with a field error for `note` with reason `required`, and nothing is written

#### Scenario: Option membership is enforced without the client
- **WHEN** a `select` field's options are `["a", "b"]` and a request sends `"c"`
- **THEN** the response is `400` with a field error naming the field, and the row count is unchanged

#### Scenario: Unusable options reject every value rather than skipping the check
- **WHEN** a `select` field's persisted `options` is `[]` or not a list, and a request supplies any value for it
- **THEN** the response is `400` with a field error saying its options are not configured, and nothing is written

#### Scenario: Declared type is enforced without the client
- **WHEN** a request sends the string `"5"` for an integer-typed field
- **THEN** the response is `400` with a field error whose reason states the expected type, and nothing is written

#### Scenario: Unknown field key is rejected
- **WHEN** a request's `values` contains a key that is not one of the form's fields
- **THEN** the response is `400` with a field error whose reason says it is not part of this form

#### Scenario: An undeclared configured field is reported as undeclared, not as required
- **WHEN** a form field marked `required: true` names a column the dataset no longer declares and a request omits it
- **THEN** the response is `400` with a field error whose reason says it is not declared by the bound dataset

#### Scenario: An unsupplied optional undeclared field is ignored
- **WHEN** an optional form field names a column the dataset no longer declares and a request omits it
- **THEN** the row is appended and the response is `201`

#### Scenario: A blank optional configured field takes the declared default
- **WHEN** a configured optional field with a declared default is sent as an empty string
- **THEN** the appended row holds the declared default for that field

#### Scenario: A required file field with no attached file is rejected
- **WHEN** a `file` field is required and a submit request supplies no file for it
- **THEN** the response is `400` with a field error with reason `required`, and nothing is written

#### Scenario: A disallowed file extension is rejected without writing anything
- **WHEN** a submit attaches a file whose extension the uploads backend does not allow
- **THEN** the response is `400` with a field error with reason `invalid`, no file is written to the uploads
  backend, and the row count is unchanged

#### Scenario: An oversized file is rejected without writing anything
- **WHEN** a submit attaches a file larger than the uploads backend's configured maximum size
- **THEN** the response is `400` with a field error with reason `invalid`, no file is written to the uploads
  backend, and the row count is unchanged

### Requirement: A rejected submit preserves the user's input

When a submit is rejected — by client-side validation, by a `400` with field errors, by any other error response, or
by a transport failure — every field SHALL keep the value the user entered. The form SHALL NOT be reset on any
rejection.

#### Scenario: Server field error keeps values
- **WHEN** the server rejects a submit with a field error for one field
- **THEN** every control, including the rejected one, still holds the value the user entered

#### Scenario: Network failure keeps values
- **WHEN** the submit request fails without a response
- **THEN** every control still holds the value the user entered

### Requirement: Every outcome is announced to assistive technology and errors are associated with their field

The form SHALL contain live regions that exist before any submit: an assertive region for failures and a polite
region for success. A rejection SHALL set the assertive region's text to a summary of what failed (or the transport
failure) and SHALL mark each rejected rendered editable control invalid with its error as its computed accessible
description. When at least one rendered editable control is rejected, focus SHALL move to the first such control;
when none is — every error names a field the form does not render or renders non-editably, or the failure is not
field-level — focus SHALL remain on the submit button and the summary SHALL name each such field. A success SHALL
set the polite region's text. Regions SHALL be emptied when the next attempt starts. These properties SHALL be
asserted by the regions' computed roles, their
text after the outcome, the control's computed ARIA state, and the focused element — never by the presence of an
alert node.

#### Scenario: Asynchronous server rejection is announced and associated
- **WHEN** the server rejects a submit with a field error for `quantity`
- **THEN** the assertive region's text names the failure, the `quantity` control is marked invalid with the error as
  its description, and it is the focused element

#### Scenario: Rejection of an unrendered field keeps focus on the submit button
- **WHEN** the only field error names a declared-required column the form does not render
- **THEN** the assertive region's text names that column, no control is marked invalid, and the submit button is the
  focused element

#### Scenario: Transport failure is announced
- **WHEN** the submit request fails without a response
- **THEN** the assertive region's text says the submit could not be completed and invites a retry

#### Scenario: Success is announced
- **WHEN** a submit succeeds
- **THEN** the polite region's text says the row was added and focus remains on the submit button

### Requirement: A successful submit resets the form unless configured not to

After a `201` response the form SHALL return every field to its initial state (prefill or empty) unless
`submit.resetOnSuccess` is `false`, in which case the entered values SHALL remain. The reset form SHALL show no field
error, whether the submit was started by the submit button or by Enter inside a field, and the focus move to the
submit button that follows a success SHALL NOT mark any field as left. A field the user leaves after that SHALL show
its error under the usual rule.

#### Scenario: Default resets
- **WHEN** `submit.resetOnSuccess` is absent and a submit succeeds
- **THEN** every field is back to its initial value

#### Scenario: Opt-out keeps values
- **WHEN** `submit.resetOnSuccess` is `false` and a submit succeeds
- **THEN** every field still holds the submitted value

#### Scenario: Enter submit leaves no field error on the reset form
- **WHEN** a required `text` field is filled and the user presses Enter inside it, and the submit succeeds
- **THEN** the polite region says the row was added, focus is on the submit button, and no field shows an error

#### Scenario: A field left after the success still reports its error
- **WHEN** after a successful Enter submit the user focuses the now-empty required field and leaves it
- **THEN** that field shows its required error

#### Scenario: Enter on an invalid form adds no row
- **WHEN** the required field is empty and the user presses Enter inside the form
- **THEN** no submit request is sent, the field shows its required error, and the polite region does not say the
  row was added

### Requirement: A transport or non-field failure is surfaced as a retryable error state

When the submit request fails without a response, or the response is an error without field errors, the form SHALL
show the response's message when one is present and a generic could-not-submit message otherwise, in the assertive
region, and SHALL leave the submit button enabled so the user can retry.

#### Scenario: Row-count bound is surfaced
- **WHEN** the server rejects because the source is at its row-count bound
- **THEN** the assertive region shows the server's message and the submit button is enabled

### Requirement: An accepted file is stored through the configured uploads backend and referenced as a `binary-ref` cell

A submit that includes a valid `file` field value SHALL store the file's bytes through the deployment's configured
uploads backend (`HELIO_UPLOADS_BACKEND`: `local` or `gcs`), the same storage abstraction and root/bucket
configuration every other uploaded-file feature uses. The appended row's cell for that field SHALL hold a
`binary-ref`-typed value carrying enough metadata (a storage key, MIME type, original filename, size) to resolve the
stored file later. A stored file's storage key SHALL always resolve within the configured uploads root/bucket; no
submitted filename or path SHALL be able to make it resolve outside that root.

#### Scenario: Local backend
- **WHEN** `HELIO_UPLOADS_BACKEND=local` and a submit attaches a valid file
- **THEN** the file's bytes are written under the configured local uploads root and the appended row's cell is a
  `binary-ref` value resolvable to that file

#### Scenario: GCS backend
- **WHEN** `HELIO_UPLOADS_BACKEND=gcs` and a submit attaches a valid file
- **THEN** the file's bytes are written to the configured GCS bucket and the appended row's cell is a `binary-ref`
  value resolvable to that file

#### Scenario: A path-like filename cannot escape the uploads root
- **WHEN** a submitted file's original filename contains path-traversal segments (e.g. `../../etc/passwd`)
- **THEN** the stored file's storage key still resolves within the configured uploads root, and the original
  filename is preserved only as display metadata, never as the storage key itself

### Requirement: A rejected submit stores no file

When a submit that includes a `file` field is rejected for any reason — a field error on the file itself or on any
other field — no bytes SHALL be written to the uploads backend on that field's account, and no row SHALL be
appended. This holds even when the file itself is valid but another field in the same submit fails.

#### Scenario: A valid file is not stored when a sibling field fails
- **WHEN** a submit attaches a valid file and also fails a required check on a different field
- **THEN** the response is `400`, no row is appended, and no file bytes are written to the uploads backend

### Requirement: A `counter`-control field's submit request carries only a signed delta

A `form` field configured with the `counter` control SHALL accept only a numeric `delta` in the submit request's
`values` map for that field's `sourceField` — no raw `value`, `occurred_at`, or running-total is ever accepted from
the client for that field. `delta` SHALL be required and non-zero-checked-only-for-type (zero is a legal delta —
e.g. a no-op click is still an event). Any other shape supplied for a `counter` field SHALL be rejected with a
structured `fieldError` before any row is built, exactly like any other field-level validation failure in this
capability (`FormSubmission.buildRow`).

#### Scenario: A valid delta is accepted
- **WHEN** a `counter` field's configured `sourceField` receives `{"delta": 1}` (or an equivalent numeric literal)
- **THEN** the field passes submit validation and the row-build proceeds

#### Scenario: A non-numeric delta is rejected
- **WHEN** a `counter` field's value is a non-numeric JSON value
- **THEN** no request/row is built and a `fieldError` names the field and states a number is required

#### Scenario: A client-supplied `occurred_at` is ignored, never trusted
- **WHEN** a submit request includes an `occurred_at`-shaped value for a `counter` field
- **THEN** the server-assigned `occurred_at` is used regardless, and the client-supplied value has no effect on
  storage or ordering

### Requirement: A counter's immediate-submit control exposes a computed pending state while a request is in flight

While a `counter` field's immediate-submit request (`handleImmediateStep`) is in flight, the counter
control SHALL expose `aria-busy="true"` on its `role="spinbutton"` element, in addition to the
existing submit-button `aria-disabled` state. This state SHALL be asserted by its computed ARIA
value in tests, never by the mere presence of a loading element in the DOM.

#### Scenario: Pending state is exposed while the request is outstanding
- **WHEN** a counter's `+`/`-` control is activated and the resulting submit request has not yet
  resolved
- **THEN** the control's computed `aria-busy` value is `"true"`

#### Scenario: Pending state clears once the request settles
- **WHEN** the outstanding submit request resolves (success or failure)
- **THEN** the control's computed `aria-busy` value is no longer `"true"`

### Requirement: A counter's displayed value reconciles to the dataset's authoritative aggregate after a successful submit

This requirement applies when the signed-in user is the form's owner (the user who owns the panel and its bound
source). A user who is not the form's owner never reads the dataset's aggregate; see "A non-owner's counter shows a
local tally and never reads the dataset". Once every request in a `counter` field's current pending burst has settled — a success, a definite
rejection, or an indeterminate failure, in any mix and in any order — the client SHALL fetch the
field's current aggregate value from the dataset (the authoritative sum of every row's `delta` for that
`sourceField`) and reconcile the displayed value against it, subject to the same generation/pending-set
staleness guards that prevent a stale fetch from overwriting a newer optimistic delta. This
reconciliation is decoupled from any downstream auto-run pipeline: it SHALL occur once the burst
quiesces regardless of whether a downstream pipeline exists for the bound dataset, or whether the
auto-run cost gate would deny one. This reconciliation is NOT conditional on which particular settle is
the one that empties the pending set: a burst that happens to quiesce on a definite-rejection settle
SHALL still trigger the fetch, exactly like a burst that quiesces on a success or an indeterminate
settle — so an earlier sibling's indeterminate outcome within the same burst is never left uncorrected
merely because a later sibling's own settle (of any kind) was the one that emptied the set. A definite
rejection's own field-level error/rollback (previous requirement) is unaffected by this reconciliation
— the two are independent: the rollback corrects the OPTIMISTIC delta immediately on that settle, while
this reconciliation corrects the DISPLAYED TOTAL once the whole burst quiesces, for every settle kind
alike; applying the reconciled total SHALL NOT clear any field-associated error the triggering (or any
other) settle in the burst has set — value-reconciliation and error-state are applied through separate
mechanisms so that one can never incidentally clear the other. Only when the settle that ultimately
empties the pending set was itself an **indeterminate** failure (no response), and the resulting
reconciliation fetch also fails, SHALL the optimistic value be left as-is (never silently discarded)
and the assertive region announce that the current value could not be confirmed, distinctly from a
definite-rejection error. A reconciliation fetch's own failure when triggered by a **success** or a
**definite-rejection** settle SHALL NOT produce this (or any other) new announcement — a successful
settle's own trailing fetch failure remains silent exactly as it is today (nothing was ever in doubt:
the write succeeded and the optimistic value already reflects it), and a definite-rejection settle's
own trailing fetch failure SHALL NOT overwrite or supersede that rejection's own already-announced
error text.

#### Scenario: Value reconciles after a successful submit with no downstream pipeline
- **WHEN** a counter submit succeeds and the bound dataset has no downstream pipeline at all
- **THEN** the displayed value is replaced by the dataset's own current aggregate, without waiting
  on any pipeline run

#### Scenario: Value reconciles after a successful submit even when the auto-run gate denies
- **WHEN** a counter submit succeeds and every downstream pipeline for the bound dataset is denied
  by the auto-run cost gate
- **THEN** the displayed value is still replaced by the dataset's own current aggregate, without
  spinning in a pending state indefinitely

#### Scenario: A lost acknowledgement after a committed write reconciles to the true total
- **WHEN** a counter's immediate-submit request commits on the server but the client observes a
  network failure with no response, and no other request is concurrently in flight
- **THEN** the client fetches the dataset's aggregate and the displayed value ends at the persisted
  total, not rolled back by the failed click's own delta

#### Scenario: Reconciliation is deferred until the whole burst quiesces
- **WHEN** one immediate-submit request fails with no response while a sibling request is still
  outstanding
- **THEN** no aggregate fetch occurs until the sibling also settles, exactly like the existing
  successful-settle quiesce behavior

#### Scenario: A burst that quiesces on a definite-rejection settle still reconciles an earlier sibling's indeterminate outcome
- **WHEN** an indeterminate (no-response) request settles first while a sibling request is still
  outstanding, and that sibling later settles with a definite rejection — the definite-rejection settle
  is the one that empties the pending set
- **THEN** the reconciliation fetch still fires on that settle, and the displayed value ends reflecting
  the dataset's true aggregate rather than leaving the earlier indeterminate write's outcome
  uncorrected

#### Scenario: A failed reconciliation fetch announces an unconfirmed state without discarding the value
- **WHEN** the settle that empties the pending set is itself an indeterminate (no-response) failure,
  triggering a reconciliation fetch, and that fetch itself fails
- **THEN** the displayed optimistic value is left unchanged and the assertive region announces that the
  current value could not be confirmed

#### Scenario: A reconciliation fetch failure triggered by a success settle stays silent
- **WHEN** the settle that empties the pending set is itself a success, triggering a reconciliation
  fetch, and that fetch itself fails
- **THEN** no "couldn't confirm" announcement is made and the already-correct optimistic value is left
  as displayed, exactly as before this change

#### Scenario: A reconciliation fetch failure triggered by a definite-rejection settle does not overwrite the rejection's own error
- **WHEN** the settle that empties the pending set is itself a definite rejection, triggering a
  reconciliation fetch, and that fetch itself fails
- **THEN** no "couldn't confirm" announcement is made, and the assertive region still shows the
  definite rejection's own error text, not overwritten by anything related to the failed fetch

#### Scenario: A stale reconciliation fetch triggered by any settle kind is discarded like any other
- **WHEN** a quiesce-triggered reconciliation fetch (fired from any settle kind — success, definite
  rejection, or indeterminate) is still in flight when a new immediate-submit request is activated
- **THEN** the arriving fetch response is discarded rather than overwriting the display, per the
  existing generation-guard behavior, and the new request's own eventual settlement drives a fresh
  reconciliation

### Requirement: Rapid immediate-submit activations accumulate optimistically without regressing to a stale value

While one or more counter submit requests are in flight, each new activation's optimistic delta SHALL
accumulate on top of the current displayed value, and no aggregate reconciliation SHALL be fetched
until every request from the burst has settled (the previous requirement's "no other request still
outstanding" condition) — regardless of the order in which the individual requests' responses actually
arrive. Because no reconciliation is ever fetched while any sibling request is still outstanding, the
displayed value SHALL never visibly decrease during a burst: it only ever advances optimistically
(client-side accumulation) until the one reconciliation for the whole burst lands, at which point it
holds the true, already-larger-or-equal aggregate. This guarantee SHALL also hold across the
reconciliation fetch's own round trip: if a new immediate-submit request is activated after a
reconciliation fetch has been issued but before that fetch's response arrives, the arriving fetch
response SHALL NOT overwrite the displayed value with a result that predates the new request's own
optimistic delta — a fetch whose triggering condition no longer holds by the time it resolves SHALL be
discarded rather than applied, and the new request's own eventual settlement SHALL drive a fresh,
up-to-date reconciliation instead. This applies equally when the intervening request settles (succeeds
or fails) without itself emptying the pending set — its outcome still SHALL invalidate any
already-in-flight reconciliation fetch dispatched before it, even though that settlement alone would
not have triggered a new fetch.

#### Scenario: Ten rapid increments accumulate
- **WHEN** a user activates a counter's `+` control ten times in quick succession, each by its
  configured step
- **THEN** the displayed value reflects all ten increments accumulated, without visually reverting to
  an intermediate value at any point

#### Scenario: No reconciliation is fetched until the whole burst settles
- **WHEN** two immediate-submit requests are concurrently in flight for the same counter
- **THEN** no aggregate fetch occurs while either request is still outstanding, regardless of which one
  settles first

#### Scenario: A new activation during a reconciliation fetch's own round trip is not discarded
- **WHEN** a counter's pending map empties and a reconciliation fetch is dispatched, then a new
  immediate-submit request is activated before that fetch's response arrives
- **THEN** once the fetch resolves, the displayed value is not overwritten with the stale
  pre-activation result, and still reflects the new activation's own optimistic delta

#### Scenario: A sibling's success that doesn't empty the pending set still invalidates a stale fetch
- **WHEN** a reconciliation fetch is dispatched, then a second and third request fire, the second
  succeeds while the third is still outstanding (so the pending set does not empty), and the third then
  fails (emptying the pending set without dispatching a new fetch), before the original fetch resolves
- **THEN** the original fetch's stale result is discarded on resolution, and the displayed value still
  reflects the second request's own committed contribution

#### Scenario: Reconciliation is correct even when responses arrive out of request order
- **WHEN** two immediate-submit requests are concurrently in flight, the second request's underlying
  write commits before the first's, and the first request's response nonetheless arrives at the client
  first
- **THEN** the displayed value only reconciles once both requests have settled, and the reconciled
  value correctly reflects both writes with no visible backward movement at any point

### Requirement: A counter's optimistic rollback is scoped to its own submit-request failure only

A `counter` field's optimistic value SHALL be rolled back, with a visible, announced, field-associated
error (`aria-invalid="true"` and `aria-describedby` pointing at the error text), only when its own
immediate-submit request receives a **definite rejection** — a response from the server, of any status
code, including a 4xx or 5xx with a body. A downstream pipeline run later reported as `failed`, or a
debounced auto-run silently denied by the rate/concurrency guard or the cost gate, SHALL NOT roll back
the optimistic value — the write itself already persisted in both of those cases, and reverting it
would misrepresent state that is actually true. An **indeterminate** outcome (no response received at
all — a network error, a timeout, or an aborted request) is NOT a rollback trigger; it is handled
instead by the reconciliation requirement below, unaffected by whether the burst it belongs to also
happens to quiesce on this rollback. Because multiple immediate-submit requests may be concurrently in
flight (see the accumulation requirement above), a rejected request's rollback SHALL subtract only that
request's own delta from the currently displayed value, never restore an earlier snapshot — an earlier
snapshot may no longer reflect sibling clicks that have since succeeded or are still pending. A
field-associated error set by a definite rejection SHALL be cleared on the next successful
immediate-submit settle for that field (mirroring the whole-form submit path's existing
clear-on-success behavior) — it SHALL NOT persist once a later request for the same field has
succeeded. This same field-associated error SHALL NOT be cleared by that same rejected settle's own
subsequent reconciliation (the following requirement) reading back and applying the dataset's
aggregate value — reconciling the displayed TOTAL is independent of, and SHALL NOT clear, this
requirement's field-level error/invalid state; it is cleared only by a later request's own success,
or (owner ruling on HEL-1819) by a LATER burst's reconciliation as defined in the requirement "A stale counter
rejection error is cleared once a later burst reconciles": a burst that starts after the rejection settled, that
quiesces on an indeterminate (no-response) settle, and whose reconciliation fetch succeeds and is applied. A
reconciliation within the same burst as the rejection SHALL NOT clear it. For a user who is not the form's owner, who has no
reconciliation (HEL-1784), the LATER-burst clear is instead defined by the requirement "A non-owner's stale counter
rejection error is cleared once a later burst settles without a rejection".

In the compact single-counter layout, a definite rejection's message SHALL be rendered and announced
exactly once: its text SHALL appear only in the form's always-mounted assertive region, the field SHALL
render no error text of its own for it, and the counter control's `aria-describedby` SHALL reference that
assertive region so the control's computed accessible description is the message. Exactly one element with
role `alert` within the panel SHALL contain the message. The assertive and polite regions SHALL remain
mounted with their roles whether empty or not. A form with more than one field is unaffected by this
paragraph: it keeps its form-level summary and each rejected control's own field error.

#### Scenario: A rejected submit's own trailing reconciliation does not clear its error
- **WHEN** a counter's immediate-submit request is rejected by the server, no other request is
  concurrently in flight, and the resulting quiesced reconciliation fetch (the following requirement)
  itself succeeds
- **THEN** the counter control's computed `aria-invalid` is still `"true"` and `aria-describedby` still
  resolves to the error text after that reconciliation fetch resolves

#### Scenario: A rejected submit rolls back with a visible error
- **WHEN** a counter's immediate-submit request is rejected by the server (a response with any status
  code) and no other request is concurrently in flight
- **THEN** the optimistic value is reduced by exactly that click's own delta, the counter control's
  computed `aria-invalid` is `"true"`, its computed `aria-describedby` resolves to the error text, and
  the assertive region announces the failure

#### Scenario: A compact counter's rejection message is rendered and announced once
- **WHEN** the single counter of a compact counter form has its immediate-submit request rejected by the
  server with a message
- **THEN** the message text appears exactly once in the panel, inside the assertive (`alert`) region; no
  other element with role `alert` in the panel contains it; the field renders no error text; and the
  counter control is `aria-invalid="true"` with a computed accessible description equal to the message

#### Scenario: A repeated identical rejection is announced again
- **WHEN** a compact counter step is rejected with a message, and a later step is rejected with the same message
- **THEN** the assertive region is emptied when the later step starts and holds the message again once it is
  rejected, still in exactly one place

#### Scenario: A multi-field form keeps its summary and per-field errors
- **WHEN** a form with more than one field has a submit rejected with a field error for a rendered control
- **THEN** the assertive region carries the summary and that control still shows its own field error, as before

#### Scenario: A rollback while a sibling click is still in flight subtracts only its own delta
- **WHEN** two immediate-submit requests are in flight and the first is rejected by the server while
  the second is still pending
- **THEN** the displayed value is reduced by only the first click's own delta, and the second click's
  own optimistic delta remains reflected in the display

#### Scenario: A downstream run failure does not roll back an already-persisted write
- **WHEN** a counter's immediate-submit request itself succeeded, and a downstream pipeline run it
  triggered later reports `failed` over the run-status stream
- **THEN** the counter's displayed value is not rolled back on account of that downstream failure

#### Scenario: A network failure with no response is never a rollback trigger
- **WHEN** a counter's immediate-submit request fails with no response at all (network error, timeout,
  or abort)
- **THEN** the optimistic value is NOT reduced on account of that failure alone

#### Scenario: A field-associated rejection error clears on the next successful click
- **WHEN** a counter's immediate-submit request is rejected by the server, marking the control invalid,
  and a later immediate-submit request for the same field succeeds
- **THEN** the control's computed `aria-invalid` is no longer `"true"` once that later success settles

#### Scenario: A later burst's successful reconcile after a no-response failure clears the error
- **WHEN** a counter's immediate-submit request is rejected by the server, marking the control invalid,
  and a later request, started after that rejection settled and with no other request in flight, fails
  with no response and its reconciliation fetch succeeds
- **THEN** the control's computed `aria-invalid` is no longer `"true"` once that reconciliation is applied

### Requirement: Only a caller with owner or editor access to the panel's dashboard may submit

`POST /api/panels/:id/submit` SHALL admit a caller who holds `owner` or `editor` access to the panel's dashboard,
whether or not they own the form or hold any grant on its bound source. It SHALL respond `404` when the panel is not
visible to the caller, `400` when the panel is not a `form` panel, `403` with the message
`You have view-only access to this dashboard` when the caller holds a named `viewer` grant, `404` when a signed-in
caller holds no named grant on the dashboard (including when the dashboard is public), and `404` when the form owner's bound source no longer exists, is no longer owned by the form's
owner, or the config carries no binding. The row SHALL be written as the form's owner sees their own source, with
row-level security enforced for the application database role, so a write can only ever land on a source the form's
owner owns. No row SHALL be written in any refused case. Access SHALL be re-checked on every submit, so a revoked or
downgraded grant takes effect on the next request.

#### Scenario: Editor grantee submits to the owner's source
- **WHEN** a user holding a named `editor` grant on the dashboard, with no grant on the bound source or any pipeline,
  submits a valid form
- **THEN** the response is `201` and the owner's source has exactly one more row

#### Scenario: Grantee cannot write the owner's source
- **WHEN** a user holding a named `viewer` grant on the dashboard submits
- **THEN** the response is `403` with `You have view-only access to this dashboard` and the source is unchanged

#### Scenario: Stranger cannot see the form
- **WHEN** a signed-in user with no grant on a non-public dashboard submits to one of its form panels
- **THEN** the response is `404` and the source is unchanged

#### Scenario: A signed-in stranger on a public dashboard is not admitted
- **WHEN** a signed-in user with no named grant submits to a form panel on a public dashboard
- **THEN** the response is `404` and the source is unchanged

#### Scenario: A form whose owner does not own the bound source writes nothing
- **WHEN** a form panel's owner does not own the source its binding names (for example a copy made by another user)
  and that owner submits
- **THEN** the response is `404` and no source is modified

#### Scenario: A downgraded editor is refused on the next submit
- **WHEN** an editor's grant is changed to `viewer` and they submit again
- **THEN** the response is `403` and nothing is written

#### Scenario: The dashboard owner submits a form an editor created
- **WHEN** an editor created a form panel bound to their own dataset on the dashboard and the dashboard's owner submits
  it
- **THEN** the response is `201` and the row lands on the editor's (the form owner's) source

#### Scenario: Write is bounded by row-level security as the application role
- **WHEN** the submit path runs against a database role without `BYPASSRLS`
- **THEN** the editor's submit lands in the form owner's source, and an append attempted in the editor's own database
  context against that source writes nothing

#### Scenario: Deleted bound source is reported as not found
- **WHEN** the owner submits to a form panel whose bound source has since been deleted
- **THEN** the response is `404` and nothing is written

#### Scenario: Non-form panel is rejected
- **WHEN** the panel id names a `text` panel
- **THEN** the response is `400`

### Requirement: A form's bound field declarations are readable per panel by dashboard owners and editors

The system SHALL expose `GET /api/panels/:id/form-schema` for a `form` panel, responding `200` with
`{"fields": [...]}` holding the bound dataset's declarations of exactly the fields the form configures (each
declaration as the dataset schema route returns it), in the dataset's declared order, and no other declaration. It SHALL
admit a caller with `owner` or `editor` access to the panel's dashboard, checked on every request, and respond `404`
when the panel is not visible to the caller, `403` with `You have view-only access to this dashboard` for a named
`viewer` grant, `404` for a signed-in caller with no named grant (including on a public dashboard), `400` for a
non-`form` panel, and `404` when the form owner's bound source no longer exists. The read SHALL run
as the form's owner sees their own source with row-level security enforced, and SHALL read no dataset row.

#### Scenario: Editor reads only the form's fields
- **WHEN** a dataset declares `a`, `b` and `c`, the form binds `a` and `c`, and a dashboard editor requests the route
- **THEN** the response holds the declarations of `a` and `c` only

#### Scenario: Viewer and stranger are refused
- **WHEN** a viewer grantee requests the route, and a user with no grant requests it
- **THEN** the viewer gets `403` and the stranger gets `404`

#### Scenario: Read is bounded by row-level security as the application role
- **WHEN** the route runs against a database role without `BYPASSRLS`
- **THEN** the editor receives the form owner's declarations, and the same read in the editor's own database context
  returns nothing

### Requirement: A non-owner's counter shows a local tally and never reads the dataset

When the signed-in user is not the form's owner, a `counter` field SHALL show its `+`/`-` controls and a value that
starts from the field's initial value (or empty) and moves only by the deltas of that user's own successful clicks in
this view. The client SHALL NOT request the dataset's aggregate, rows or schema routes for that form. A definite
rejection SHALL roll back that click's delta exactly as for the owner. An indeterminate failure (no response) SHALL
leave the tally as displayed and the assertive region SHALL announce that the current value could not be confirmed.

#### Scenario: An editor's clicks move a local tally without an aggregate read
- **WHEN** a dashboard editor who is not the form's owner presses `+` three times and each submit succeeds
- **THEN** the displayed value has moved by three steps and no request to `/api/data-sources/*` was made

#### Scenario: An editor's compact counter is enabled with only the bound field's declaration
- **WHEN** a non-owner opens a form whose single field is a counter, and the schema it received holds only that field's
  declaration (no `occurred_at`/`value`)
- **THEN** the `+`/`-` controls are enabled, show no configuration issue, and `+` submits

#### Scenario: An editor's indeterminate click is announced as unconfirmed
- **WHEN** a non-owner's counter submit fails with no response
- **THEN** the tally is left as displayed and the assertive region announces that the value could not be confirmed

### Requirement: A counter submit is refused when the dataset no longer has the counter row shape

When a form configures a `counter` field, the submit SHALL be validated, against the dataset declaration read under
the write lock, for the counter row shape the form required when it was configured (a field named `occurred_at` of type
timestamp, and a field named `value` that is numeric and not required). If the shape no longer holds, the submit SHALL write nothing and respond `400` for every
submitter, the form's owner included.

#### Scenario: Renamed occurred_at refuses the counter write
- **WHEN** the owner renames the dataset's `occurred_at` field after configuring a counter form, and then an editor
  presses `+`
- **THEN** the response is `400` with the generic "form no longer matches its dataset" message and no row is written

#### Scenario: Dropped value refuses the counter write
- **WHEN** the owner drops the dataset's `value` field after configuring a counter form, and an editor presses `+`
- **THEN** the response is `400` with the generic message and no row is written

#### Scenario: The owner's direct submit is refused too
- **WHEN** the form's owner submits the same counter form through the API
- **THEN** the response is `400` and no row is written

### Requirement: A non-owner submitter learns nothing of the dataset beyond the form's own fields

For a submitter who is not the form's owner, a rejected submit SHALL NOT name any declared field the form does not
configure: such field errors SHALL be dropped and the message SHALL say the form no longer matches its dataset. A
row-limit rejection SHALL NOT state the limit. The form's owner SHALL receive the existing, unfiltered errors.

#### Scenario: An unbound required field is not disclosed to an editor
- **WHEN** the dataset declares a required field `secret_note` with no default that the form does not configure, and an
  editor submits
- **THEN** the `400` response does not contain `secret_note` and its message says the form no longer matches its dataset

#### Scenario: The owner still sees the precise error
- **WHEN** the form's owner submits in the same situation
- **THEN** the `400` response's `fieldErrors` names `secret_note`

#### Scenario: An editor cannot probe which fields the dataset declares
- **WHEN** an editor submits the form's configured values plus an extra key the dataset declares but the form does not
  configure, and separately the same values plus an extra key the dataset does not declare
- **THEN** the two `400` response bodies are identical

#### Scenario: A non-owner's row-limit rejection states no number
- **WHEN** the dataset is at its row limit and an editor submits
- **THEN** the `400` message contains no digit

### Requirement: A write by a non-owner is attributed to its submitter and its auto-run to the pipeline owner

A submit that appends a row SHALL record an audit event for the append whose actor is the submitter and which names
the panel. A keyed submit replayed without appending SHALL record none (see "A duplicate keyed submit is replayed
only to its own submitter and panel, with no side effects"). Any downstream auto-run the write schedules SHALL be
submitted as, and counted against, the pipeline's owner (their HEL-505 rate limit and concurrency cap), and the run
SHALL record the last writer before it fired as the user who triggered it, as an editor's manual run does.

#### Scenario: An editor's submit triggers an auto-run counted against the pipeline owner
- **WHEN** an editor submits to a form whose dataset feeds an auto-runnable pipeline and the debounce fires
- **THEN** the run is in the pipeline owner's run history, counts toward the owner's concurrency cap, and its
  triggering user is the editor

#### Scenario: The audit event names the editor
- **WHEN** an editor submits successfully and a row is appended
- **THEN** the append's audit event has the editor as actor and carries the panel id

### Requirement: A stale counter rejection error is cleared once a later burst reconciles

When the signed-in user is the form's owner and a counter's field-associated error was set by a definite rejection in an EARLIER burst of immediate-submit
activations, and the current burst quiesces on an indeterminate (no-response) settle whose reconciliation fetch
succeeds and is applied, the client SHALL clear that field-associated error, so the control is no longer
`aria-invalid` and no longer shown in the error colour. A definite rejection that settled within the CURRENT burst
SHALL keep its field-associated error after the burst's reconciliation is applied (the existing rule that applying a
reconciled total never clears an error set within the burst is unchanged). A reconciliation that fails, or whose
result is discarded as stale, SHALL NOT clear the error. A user who is not the form's owner never reconciles; their stale-error clear is
defined by the requirement "A non-owner's stale counter rejection error is cleared once a later burst settles without
a rejection".

#### Scenario: Rejection, then a no-response failure, then a successful reconcile
- **WHEN** a compact counter step is definitely rejected (the control becomes `aria-invalid="true"`)
- **AND** a later step, started after that rejection settled, fails with no response
- **AND** that step's reconciliation fetch succeeds
- **THEN** the control is not `aria-invalid` and its value is not shown in the error colour

#### Scenario: A rejection in the same burst keeps its error
- **WHEN** two steps are in flight at once, one is definitely rejected and the other then fails with no response
- **AND** the burst's reconciliation fetch succeeds
- **THEN** the control stays `aria-invalid="true"` and the rejection message stays in the alert region

#### Scenario: A failed reconciliation leaves the error
- **WHEN** the form's owner's step after an earlier rejection fails with no response and its reconciliation fetch
  also fails
- **THEN** the control's field-associated error is not cleared by that settle

### Requirement: A non-owner's stale counter rejection error is cleared once a later burst settles without a rejection

When the signed-in user is not the form's owner, and a compact counter's field-associated error was set by a definite
rejection in an EARLIER burst of immediate-submit activations, the client SHALL clear that field-associated error when
the current burst quiesces and no definite rejection settled within the current burst, so the control is no longer
`aria-invalid` and no longer shown in the error colour. A definite rejection that settled within the CURRENT burst
SHALL keep its field-associated error. The rejection text SHALL remain carried by the form's assertive (alert) region,
and the alert and status regions SHALL stay mounted. An indeterminate settle SHALL still announce that the value could
not be confirmed.

#### Scenario: An editor's rejection, then a no-response step
- **WHEN** a non-owner's compact counter step is definitely rejected (the control becomes `aria-invalid="true"`)
- **AND** a later step, started after that rejection settled, fails with no response
- **THEN** the control is not `aria-invalid` and its value is not shown in the error colour
- **AND** the assertive region announces that the value could not be confirmed

#### Scenario: An editor's rejection in the same burst keeps its error
- **WHEN** two of a non-owner's steps are in flight at once, one is definitely rejected and the other then fails with
  no response
- **THEN** the control stays `aria-invalid="true"`

### Requirement: A keyed JSON submit appends at most one row per key

The JSON submit body (`POST /api/panels/:id/submit`) SHALL accept an optional top-level `submitKey`, a UUID string;
any other `submitKey` value SHALL be rejected with `400` and nothing written. A submit with no `submitKey` SHALL
behave exactly as before this requirement. Within the bound dataset's existing write lock, a keyed submit SHALL look
up a row of that dataset carrying the same key before validating or appending. When none exists, the submit SHALL
append as before and record the key, the submitter and the panel on the appended row. The key SHALL be kept for as
long as that row exists. The multipart (file-attached) submit SHALL NOT read or store a key.

#### Scenario: A same-key re-send appends no second row
- **WHEN** a submitter submits with key K, the row is appended, and the same submitter re-sends to the same panel
  with key K
- **THEN** the dataset holds exactly one row for K and the re-send answers `200` with the response shape of the
  original submit, built from the original row

#### Scenario: A submit with no key is unchanged
- **WHEN** a submit carries no `submitKey`
- **THEN** it appends one row and answers `201` exactly as before

#### Scenario: A malformed key is rejected
- **WHEN** `submitKey` is not a UUID string
- **THEN** the server answers `400` and appends nothing

### Requirement: A duplicate keyed submit is replayed only to its own submitter and panel, with no side effects

A same-key hit SHALL be replayed only when both the recorded submitter and the recorded panel match the current
request; any other hit SHALL answer `409` and SHALL NOT reveal the original row. A replay SHALL be masked for a
submitter who is not the form's owner exactly as a fresh submit is (no `seq`). A replay or a `409` SHALL write
nothing, record no audit event, trigger no auto-run, re-arm no debounce and update no `triggered_by_user_id`, and
its response SHALL list no denied pipelines.

#### Scenario: A different submitter's same-key submit is refused
- **WHEN** submitter A appended with key K and submitter B submits to the same dataset with key K
- **THEN** B gets `409`, nothing is appended, and the response carries no row id or `seq`

#### Scenario: A different panel's same-key submit is refused
- **WHEN** a key K row was appended through panel P1 and the same submitter submits key K through panel P2 bound to
  the same dataset
- **THEN** the submit gets `409` and nothing is appended

#### Scenario: A replay schedules no auto-run
- **WHEN** a same-key replay is answered for a dataset that feeds an auto-runnable pipeline
- **THEN** no debounce row is written or updated and no audit event is recorded for the replay

#### Scenario: A key whose submitter or panel was deleted can only conflict
- **WHEN** the panel or the user recorded on a keyed row is deleted
- **THEN** the row survives with that reference cleared, and a later submit with the same key gets `409`

### Requirement: The client retries a no-response submit with the same key, at most twice

The web client SHALL generate a fresh key for every JSON form submit and every counter click, and SHALL send it as
`submitKey`. When a request gets no HTTP response, the client SHALL re-send the same body with the same key, at most
2 more times with a short backoff, before treating the submit as indeterminate; any HTTP response, success or error,
SHALL end the retries. A manual re-click or re-submit SHALL use a new key. The counter's optimistic value SHALL be
adjusted once per click regardless of retries, and a replayed `200` SHALL be handled as an ordinary success.

#### Scenario: A lost acknowledgement is recovered without a double count
- **WHEN** a counter click's first request commits but its response is lost, and the automatic retry with the same
  key gets the replayed `200`
- **THEN** the dataset holds one row for the click, the counter shows one increment, and no error is announced

#### Scenario: Retries stop after two
- **WHEN** a submit and both of its retries get no HTTP response
- **THEN** exactly three requests were sent, all with the same key, and the existing indeterminate handling runs
