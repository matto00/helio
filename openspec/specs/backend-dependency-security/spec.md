# backend-dependency-security Specification

## Purpose
Keeps the backend's transitive lz4-java, aircompressor and ZooKeeper dependencies on versions with no known OSV advisory, and keeps the osv-scanner suppression list equal to what an unsuppressed scan reports.

## Requirements

### Requirement: Backend lz4-java resolves to an advisory-free version
The backend build SHALL resolve exactly one lz4-java artifact on the compile classpath, and it SHALL be
`at.yawk.lz4:lz4-java` at a version for which OSV reports no lz4-java advisory (>= 1.11.4). `backend/osv-scanner.toml` SHALL NOT suppress any lz4-java advisory.

#### Scenario: SBOM carries a single fixed lz4-java
- **WHEN** `sbt generateSbom` is run in `backend/`
- **THEN** `target/sbom.cdx.json` contains exactly one component named `lz4-java`, in group `at.yawk.lz4`, version >= 1.11.4

#### Scenario: osv-scanner reports no lz4-java finding
- **WHEN** `osv-scanner scan --sbom=target/sbom.cdx.json --config=osv-scanner.toml` is run in `backend/`
- **THEN** no finding is reported for `lz4-java`

#### Scenario: Spark LZ4 codec still works
- **WHEN** Spark's `lz4` compression codec round-trips a payload on the backend's resolved classpath
- **THEN** the decompressed bytes equal the input

### Requirement: Backend aircompressor resolves to an advisory-free version
The backend build SHALL resolve exactly one `io.airlift:aircompressor` artifact on the compile classpath, at a version
for which OSV reports no aircompressor advisory (>= 2.0.3). `backend/osv-scanner.toml` SHALL NOT suppress any
aircompressor advisory.

#### Scenario: SBOM carries a single fixed aircompressor
- **WHEN** `sbt generateSbom` is run in `backend/`
- **THEN** `target/sbom.cdx.json` contains exactly one component named `aircompressor`, group `io.airlift`, version >= 2.0.3

#### Scenario: an aircompressor-backed codec of the Spark line still round-trips
- **WHEN** a codec that Spark 3.5.9's own dependency (ORC or Parquet) implements on `io.airlift.compress` compresses
  and decompresses a payload on the backend's resolved classpath
- **THEN** the decompressed bytes equal the input, and the `io.airlift.compress` classes load from the >= 2.0.3 jar

### Requirement: Backend ZooKeeper resolves to an advisory-free version
The backend build SHALL resolve `org.apache.zookeeper:zookeeper` and `org.apache.zookeeper:zookeeper-jute` at one
matching version for which OSV reports no ZooKeeper advisory. `backend/osv-scanner.toml` SHALL NOT suppress any
ZooKeeper advisory.

#### Scenario: SBOM carries fixed ZooKeeper artifacts
- **WHEN** `sbt generateSbom` is run in `backend/`
- **THEN** `target/sbom.cdx.json` has exactly one `zookeeper` and one `zookeeper-jute` component, same version, and
  osv-scanner reports no finding for either

#### Scenario: Spark's Curator client still links against the upgraded ZooKeeper
- **WHEN** a Curator client (the library Spark's ZooKeeper recovery path uses) is created, started and closed against
  an unreachable address on the backend's resolved classpath
- **THEN** no `LinkageError` (e.g. `NoSuchMethodError`, `NoClassDefFoundError`) is thrown

### Requirement: osv-scanner suppressions equal an unsuppressed scan
Every `[[IgnoredVulns]]` entry in `backend/osv-scanner.toml` SHALL correspond to an advisory reported by an
unsuppressed osv-scanner run (the CI version and invocation) on the current SBOM, and SHALL carry a written reason and
an `ignoreUntil` no more than 90 days after it was last reviewed.

#### Scenario: suppression list matches the scan
- **WHEN** osv-scanner v2.5.1 scans `target/sbom.cdx.json` with an empty config
- **THEN** the set of reported advisory ids equals the set of `[[IgnoredVulns]]` ids in `backend/osv-scanner.toml`
