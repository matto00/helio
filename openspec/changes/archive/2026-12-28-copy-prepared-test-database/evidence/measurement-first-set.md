# first set (uneven background load), mean of the four shard runs
classes 118, with a database 70, of those on a copy 64, opted out 6; tests per run [980, 980, 980, 980]

| run | rc | setup all (s) | setup db classes (s) | setup classes on a copy (s) | median setup, copy classes (s) | test time all (s) | setup + test (s) | test JVM span (s) | sbt wall (s) | /tmp peak delta (MB) | prepared folder (MB) |
|---|---|---|---|---|---|---|---|---|---|---|---|
| today1 | 0 | 81.2 | 78.2 | 73.6 | 1.05 | 191.7 | 272.9 | 186.1 | 194.5 | 175 | 0.0 |
| new1 | 0 | 41.7 | 38.4 | 33.1 | 0.40 | 214.0 | 255.8 | 185.7 | 195.1 | 5895 | 47.2 |
| today2 | 0 | 75.1 | 72.3 | 68.0 | 0.99 | 180.5 | 255.5 | 175.9 | 183.8 | 157 | 0.0 |
| new2 | 0 | 41.6 | 38.5 | 32.7 | 0.40 | 228.4 | 270.0 | 203.1 | 211.3 | 290 | 47.2 |

| mean of two runs | today (s) | new (s) | saved (s) | saved | per pair |
|---|---|---|---|---|---|
| setup, database classes | 75.2 | 38.4 | 36.8 | 48.9% | 50.9%, 46.8% |
| setup, classes on a copy | 70.8 | 32.9 | 37.9 | 53.6% | 55.0%, 52.0% |
| setup, all classes | 78.1 | 41.7 | 36.5 | 46.7% | 48.6%, 44.6% |
| test time, all classes | 186.1 | 221.2 | -35.1 | -18.9% | -11.7%, -26.5% |
| net: setup + test, all classes | 264.2 | 262.9 | 1.3 | 0.5% | 6.3%, -5.7% |
| test JVM span (the slower one) | 181.0 | 194.4 | -13.4 | -7.4% | 0.2%, -15.5% |
| sbt wall | 189.1 | 203.2 | -14.1 | -7.4% | -0.3%, -15.0% |

net as a share of the database classes' setup today: 1.8%
largest test-time rises: [('ImagePanelCaptionPatchSpec', 0.66), ('UserPreferencesCanvasRoutesSpec', 0.7), ('PublicRouteOwnerIdLeakSpec', 0.9), ('SourceScopedSampleRoutesSpec', 0.94), ('PanelDeleteLayoutStripSpec', 0.99), ('DraftPreviewHeapSpec', 23.03)]
largest test-time falls: [('OutputReferenceMarksSeamSpec', -0.11), ('AskGranteeRlsSpec', -0.07), ('PasswordResetSigningSecretSpec', -0.07), ('PipelineSchedulerServiceDetachedRetentionSpec', -0.06), ('ApiRoutesCorsExposeRunGuardSpec', -0.06), ('SchemaUnitAssistantRunClaimSpec', -0.05)]
median test-time change per copy class: 0.081 s

## DraftPreviewHeapSpec alone

| run | rc | setup incl. JVM start (s) | test time (s) | per test (s) |
|---|---|---|---|---|
| heap-today1 | 0 | 4.3 | 94.3 | 91.5 0.0 0.0 0.0 0.0 1.7 0.1 0.9 |
| heap-new1 | 0 | 4.1 | 83.9 | 81.1 0.0 0.0 0.0 0.0 1.7 0.1 0.9 |
| heap-today2 | 0 | 3.7 | 85.8 | 83.0 0.0 0.0 0.0 0.0 1.8 0.1 0.9 |
| heap-new2 | 0 | 4.4 | 96.4 | 93.0 0.0 0.0 0.0 0.0 2.0 0.1 1.2 |
| heap-today3 | 0 | 4.4 | 87.8 | 85.0 0.0 0.0 0.0 0.0 1.7 0.1 0.9 |
| heap-new3 | 0 | 4.1 | 84.3 | 81.5 0.0 0.0 0.0 0.0 1.7 0.1 0.9 |
today: test time mean 89.3 s, range 85.8 to 94.3
new: test time mean 88.2 s, range 83.9 to 96.4
