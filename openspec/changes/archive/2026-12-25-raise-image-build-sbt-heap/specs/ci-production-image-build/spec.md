## ADDED Requirements

### Requirement: The image build gives sbt a measured heap and shows it
The production backend image's builder stage SHALL run sbt with an explicit maximum heap, chosen from a measurement recorded in the repository, that takes effect with a plain `docker build` and no build argument. The build log SHALL show the maximum heap the JVM really got. The heap SHALL apply to the builder stage only; the runtime stage's JVM settings SHALL NOT change.

#### Scenario: plain build
- **WHEN** `docker build .` runs with no build argument
- **THEN** sbt's JVM reports the configured maximum heap in the build log for both the dependency-resolution and the assembly step

#### Scenario: runtime image
- **WHEN** the final image's configuration is compared with the one from before this requirement
- **THEN** it is identical

### Requirement: CI fails before the image build runs out of heap
The CI docker-image job SHALL check the build log and SHALL fail, naming the file and the setting to raise, when the configured heap did not take effect or when sbt reported that garbage collection took more than half of its measuring window. The deploy workflow SHALL NOT be gated by this check. A failed image build SHALL still fail the build step itself.

#### Scenario: heap is tight
- **WHEN** the image builds but its log contains sbt's `were spent in GC` warning
- **THEN** the docker-image job fails and the message says where to raise the heap

#### Scenario: heap setting has no effect
- **WHEN** the log shows a maximum heap other than the configured one, or shows none
- **THEN** the docker-image job fails

#### Scenario: one sbt step shows no heap
- **WHEN** only the dependency-resolution step, or only the assembly step, shows the configured heap, however many lines it shows
- **THEN** the docker-image job fails

#### Scenario: healthy build
- **WHEN** both sbt steps show the configured heap and there is no such warning
- **THEN** the check passes
