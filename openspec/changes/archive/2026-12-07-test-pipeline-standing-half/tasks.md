## Standing Constraints

None agreed yet.

### Tests

## 1. Pipeline-half cases

- [x] 1.1 Add a private helper in `DashboardPipelineFedFlagSpec` inserting an `outputs` row with a given creator on a given pipeline
- [x] 1.2 Case: creator B has dashboard `editor`, no pipeline grant: flag `false`, panel list `removed`
- [x] 1.3 Case: creator B has dashboard `editor`, pipeline `viewer` grant: flag `false`, panel list `removed`
- [x] 1.4 Positive control: creator B has dashboard `editor`, pipeline `editor` grant: flag `true`, panel list live
- [x] 1.5 Run the full spec green on unmutated code; save output as `.txt` evidence

## 2. Mutation reds

- [x] 2.1 M1: drop the pipeline half from `OutputStanding.Predicate`; run the full spec; record red (1.2, 1.3) and green 1.4; restore
- [x] 2.2 M2: drop the pipeline half only in `pipelineFedDashboardIds`; run the full spec; record red flag assertions; restore
- [x] 2.3 Commit the mutation evidence (`.txt`, with the mutation diff as text); confirm no production file differs from base
- [x] 2.4 Run `DashboardListStatementCountSpec` and the full `DashboardPipelineFedFlagSpec` green after restore
