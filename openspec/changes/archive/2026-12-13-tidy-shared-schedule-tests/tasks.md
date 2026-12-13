## Standing Constraints

## 1. RLS spec: names before roles

- [x] 1.1 Record the baseline failure message of the current spec under a leak mutation (and a duplicate-item mutation); commit as .txt evidence
- [x] 1.2 Add a names-multiset assertion naming extra/missing/duplicated pipelines before every role assertion in `PipelineScheduleSharedListRlsRoutesSpec`
- [x] 1.3 Re-run both mutations: the failure names the leaked pipeline and catches the duplicate; revert mutations; full spec green

## 2. e2e "one schedule read"

- [x] 2.1 Determine whether the side list issues exactly one schedule-list GET (read the fetch path; run the spec repeatedly)
- [x] 2.2 If stable: assert the count (= 1, with include=shared) after the side list settles; prove with a second-read mutation (red), revert. Otherwise remove the comment and record why
- [x] 2.3 Full spec file green, at least 5 consecutive passes if an assertion was added

## 3. Schema: source nextRunAt optional

- [x] 3.1 In `PipelineScheduleListRoutesSpec` ("GET /api/pipeline-schedules" group), add a route-produced test: a source whose only enabled pipeline has no next run, its entry has no `nextRunAt` key, and the raw body validates against the schema; run it red on the current schema (required violation names `nextRunAt`) and commit the red run (.txt)
- [x] 3.2 Drop `nextRunAt` from `$defs.source.required` and update the description; test green
- [x] 3.3 Confirm the frontend type/normalizer and backend serializer agree; run the schema-drift check and the existing schedule seam spec
