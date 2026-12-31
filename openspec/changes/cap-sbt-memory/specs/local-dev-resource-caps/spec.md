## ADDED Requirements

### Requirement: The local sbt JVM has a heap cap set in the repository
A plain `sbt` started in `backend/` SHALL run with a maximum heap of 6 GB that comes from tracked files, not from the machine's memory
size, unless the sbt runner itself passes a maximum heap (the official runner passes 1 GB when it finds no memory option). A maximum heap
given for one run as `sbt -J-Xmx<size>` or `JAVA_TOOL_OPTIONS=-Xmx<size>` SHALL win over it with every runner, and the documentation SHALL
name both and say what `SBT_OPTS` does with each runner. The heap of the sbt JVM in every CI job and in the backend image build SHALL be the one those pass or their
runner chooses, unaffected by the repository's cap.

#### Scenario: Plain sbt on a developer's computer
- **WHEN** `sbt` starts in `backend/` through a runner that passes no maximum heap of its own (sbt-extras), and none is given
- **THEN** the sbt JVM's maximum heap is 6 GB, not a quarter of the machine's memory

#### Scenario: Plain sbt with the official runner
- **WHEN** `sbt --server` starts in `backend/` through the official runner with no memory option given
- **THEN** the sbt JVM's maximum heap is that runner's own 1 GB

#### Scenario: One-off override
- **WHEN** `sbt -J-Xmx3g` starts in `backend/`, or `sbt` starts with `JAVA_TOOL_OPTIONS=-Xmx3g`
- **THEN** the sbt JVM's maximum heap is 3 GB, and the next plain `sbt` is back at its default

#### Scenario: CI and the image build
- **WHEN** a CI job or the backend image build starts sbt
- **THEN** the sbt JVM's maximum heap is the same as before the repository had a cap
