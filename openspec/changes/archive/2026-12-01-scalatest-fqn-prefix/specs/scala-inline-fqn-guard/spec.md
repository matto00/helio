## ADDED Requirements

### Requirement: Inline-FQN guard covers the org.scalatest namespace

`npm run check:scala-quality` SHALL fail on any non-exempt line in `backend/src/main/scala` or `backend/src/test/scala`
that contains an inline qualified reference beginning with `org.scalatest.` followed by a word character. The existing
exemptions (import/package declarations, string literals, comments) SHALL apply unchanged. The repository's own Scala
sources SHALL pass the widened check, each previously inline use being replaced by an import. The guard's selftest SHALL
carry a red case for this prefix, so removing it again fails `npm run check:scala-quality`.

#### Scenario: Inline org.scalatest mixin fails the check

- **WHEN** a Scala source line outside an import declaration is `class FooSpec extends AnyWordSpec with org.scalatest.BeforeAndAfterEach`
- **THEN** the check reports a violation for that line and exits non-zero

#### Scenario: An org.scalatest import stays exempt

- **WHEN** a line is `import org.scalatest.BeforeAndAfterEach`
- **THEN** no violation is reported

#### Scenario: Removing the prefix fails the selftest

- **WHEN** `org.scalatest.` is removed from the guard's prefix list
- **THEN** `npm run check:scala-quality` exits non-zero because the selftest fails
