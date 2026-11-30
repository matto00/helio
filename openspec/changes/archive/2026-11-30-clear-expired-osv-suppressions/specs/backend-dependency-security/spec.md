## ADDED Requirements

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
