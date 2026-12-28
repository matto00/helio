classes 118, with a database 70, of those on a copy 64, opted out 6; tests per run [980, 980, 980, 980]

| run | rc | setup all (s) | setup db classes (s) | setup classes on a copy (s) | median setup, copy classes (s) | test time all (s) | setup + test (s) | test JVM span (s) | sbt wall (s) | /tmp peak delta (MB) | prepared folder (MB) |
|---|---|---|---|---|---|---|---|---|---|---|---|
| q-today1 | 0 | 77.7 | 74.8 | 70.3 | 1.00 | 190.5 | 268.1 | 185.7 | 193.6 | 170 | 0.0 |
| q-new1 | 0 | 40.2 | 37.2 | 32.5 | 0.39 | 194.8 | 235.0 | 168.0 | 176.7 | 251 | 47.2 |
| q-today2 | 0 | 72.4 | 69.8 | 65.6 | 0.96 | 175.1 | 247.4 | 170.1 | 177.7 | 169 | 0.0 |
| q-new2 | 0 | 36.3 | 33.8 | 29.4 | 0.36 | 174.5 | 210.8 | 152.7 | 160.2 | 222 | 47.2 |

| mean of two runs | today (s) | new (s) | saved (s) | saved | per pair |
|---|---|---|---|---|---|
| setup, database classes | 72.3 | 35.5 | 36.8 | 50.9% | 50.3%, 51.6% |
| setup, classes on a copy | 67.9 | 31.0 | 37.0 | 54.4% | 53.7%, 55.2% |
| setup, all classes | 75.0 | 38.3 | 36.8 | 49.0% | 48.3%, 49.8% |
| test time, all classes | 182.8 | 184.7 | -1.9 | -1.0% | -2.3%, 0.3% |
| net: setup + test, all classes | 257.8 | 222.9 | 34.9 | 13.5% | 12.4%, 14.8% |
| test JVM span (the slower one) | 177.9 | 160.4 | 17.5 | 9.9% | 9.5%, 10.2% |
| sbt wall | 185.7 | 168.5 | 17.2 | 9.3% | 8.7%, 9.8% |

net as a share of the database classes' setup today: 48.2%
largest test-time rises: [('PasswordResetWebhookSpec', 0.24), ('PipelineSharedListRlsRoutesSpec', 0.25), ('FormSubmitRoutesFilesAndCounterSpec', 0.28), ('UserPreferencesCanvasRoutesSpec', 0.29), ('PublicRouteOwnerIdLeakSpec', 0.35), ('SourceScopedSampleRoutesSpec', 0.4)]
largest test-time falls: [('DraftPreviewHeapSpec', -0.78), ('StoredRootClaimSpec', -0.13), ('PartDeleteDraftSaveRowsSpec', -0.13), ('S3SourceServiceSpec', -0.09), ('AgentMemoryRepositorySpec', -0.09), ('AssistantInsightNoRenderSpec', -0.08)]
median test-time change per copy class: 0.014 s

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
