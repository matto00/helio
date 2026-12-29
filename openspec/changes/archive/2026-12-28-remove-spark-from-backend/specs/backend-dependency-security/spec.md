## REMOVED Requirements

### Requirement: Backend lz4-java resolves to an advisory-free version
**Reason**: Replaced by "Parquet's lz4-java resolves to an advisory-free version" below: its codec scenario was Spark's own codec.
**Migration**: None. The version floor and the suppression rule carry over unchanged.

### Requirement: Backend ZooKeeper resolves to an advisory-free version
**Reason**: Only Spark brought ZooKeeper. It no longer ships.
**Migration**: None. If a library brings it back, the SBOM scan in CI judges it.

### Requirement: Backend aircompressor resolves to an advisory-free version
**Reason**: Replaced by "Parquet's aircompressor resolves to an advisory-free version" below: its codec scenario was written for ORC in the Spark line.
**Migration**: None. The version floor and the suppression rule carry over unchanged.

## ADDED Requirements

### Requirement: The backend ships no Spark, and declares what its Parquet reader needs
The backend's compile classpath SHALL contain no `org.apache.spark` artifact. The build SHALL declare directly every library the Parquet reader needs at run time that `parquet-hadoop` does not bring itself (`hadoop-client-api`, `hadoop-client-runtime` and `at.yawk.lz4:lz4-java`), because a missing one compiles and fails only when a file is read. It SHALL likewise declare `org.scala-lang:scala-reflect`, which Slick needs at run time: without it the server's queries fail while every test on the larger test classpath passes.

#### Scenario: SBOM has no Spark
- **WHEN** `sbt generateSbom` is run in `backend/`
- **THEN** `target/sbom.cdx.json` has no component in group `org.apache.spark`, and has `lz4-java` and `scala-reflect`, and `hadoop-client-api` and `hadoop-client-runtime` at one matching version

#### Scenario: The server's classpath links without the test dependencies
- **WHEN** every class of the backend, Slick, Pekko and parboiled is linked on the compile classpath alone
- **THEN** none fails with a missing class

#### Scenario: The built image reads Parquet
- **WHEN** the backend image is built and its Parquet read check is given a snappy, a zstd and an LZ4 file
- **THEN** each is read

### Requirement: Parquet's lz4-java resolves to an advisory-free version
The backend build SHALL resolve exactly one lz4-java artifact on the compile classpath, and it SHALL be
`at.yawk.lz4:lz4-java` at a version for which OSV reports no lz4-java advisory (>= 1.11.4). `backend/osv-scanner.toml` SHALL NOT suppress any lz4-java advisory.

#### Scenario: SBOM carries a single fixed lz4-java
- **WHEN** `sbt generateSbom` is run in `backend/`
- **THEN** `target/sbom.cdx.json` contains exactly one component named `lz4-java`, in group `at.yawk.lz4`, version >= 1.11.4

#### Scenario: osv-scanner reports no lz4-java finding
- **WHEN** `osv-scanner scan --sbom=target/sbom.cdx.json --config=osv-scanner.toml` is run in `backend/`
- **THEN** no finding is reported for `lz4-java`

#### Scenario: A Parquet file in the LZ4 codec reads
- **WHEN** the Parquet reader is given a file whose columns use the `LZ4` codec
- **THEN** its rows are returned

### Requirement: Parquet's aircompressor resolves to an advisory-free version
The backend build SHALL resolve exactly one `io.airlift:aircompressor` artifact on the compile classpath, at a version
for which OSV reports no aircompressor advisory (>= 2.0.3). `backend/osv-scanner.toml` SHALL NOT suppress any
aircompressor advisory.

#### Scenario: SBOM carries a single fixed aircompressor
- **WHEN** `sbt generateSbom` is run in `backend/`
- **THEN** `target/sbom.cdx.json` contains exactly one component named `aircompressor`, group `io.airlift`, version >= 2.0.3

#### Scenario: Parquet's aircompressor-backed codec still round-trips
- **WHEN** a codec that `parquet-hadoop` implements on `io.airlift.compress` compresses and decompresses a payload on
  the backend's resolved classpath
- **THEN** the decompressed bytes equal the input, and the `io.airlift.compress` classes load from the >= 2.0.3 jar
