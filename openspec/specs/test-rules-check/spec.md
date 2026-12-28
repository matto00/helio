# test-rules-check Specification

## Purpose
Holds every change to the owner's test rules in CONTRIBUTING.md as far as a script can see them, judging only the tests
and files that the change adds or removes.

## Requirements

### Requirement: The rules, the numbers and the labels agree
`test-rules.json` SHALL hold the browser seconds per ticket, the runner minutes per CI run and the browser test labels.
The check SHALL fail when the file can't be read or is malformed, or when the `## Test rules` section of CONTRIBUTING.md
does not state both numbers and every label.

#### Scenario: The text and the file disagree
- **WHEN** `test-rules.json` says 45 seconds and the section states another number
- **THEN** the check fails and names both files

### Requirement: Only the change is judged, and an unreadable change fails
The check SHALL compare the change's base and head: the merge commit and its first parent in CI on a pull request, the
commit and its parent on main, and the index and the merge base with `origin/main` locally. It SHALL fail with the
command that fixes it when it can't read either side. It SHALL print the mode, both commits and the number of files compared.

#### Scenario: Existing files are left alone
- **WHEN** a change edits the body of an unlabelled test in an existing file named after a ticket
- **THEN** the check passes

#### Scenario: History too shallow in CI
- **WHEN** the check runs in CI and HEAD has no readable first parent
- **THEN** it fails and names the missing checkout depth

#### Scenario: Merging main into a lane
- **WHEN** a merge of `origin/main` is being committed and main added files that would be flagged
- **THEN** those files are not judged as the lane's change

### Requirement: A new browser test carries a label
A browser test that is new in the change SHALL carry at least one tag listed in `test-rules.json`, on itself or on a
`describe` around it. A test moved, split or reworded with the same body SHALL NOT count as new.

#### Scenario: New test in an existing file without a label
- **WHEN** a change adds a test without a listed tag to an existing browser file
- **THEN** the check fails with the file, the line and the labels to choose from

#### Scenario: Test moved to another file
- **WHEN** an unlabelled test moves to another browser file with its title unchanged
- **THEN** the check does not ask for a label

#### Scenario: New spec that only calls a shared suite
- **WHEN** a change adds a browser spec file in which no test is read and no `describe` carries a listed label
- **THEN** the check fails and shows the `describe` that answers it

#### Scenario: Suite call moved or split off
- **WHEN** every line of such a file, imports aside, was in a changed browser file and some of them left it, or it
  calls suites that file calls with only list entries that left it
- **THEN** the check does not ask for a label

#### Scenario: One entry claimed twice
- **WHEN** one list entry leaves a file and two new places list it
- **THEN** the entry excuses one of them, and the check asks for a label on the other new file

### Requirement: A new browser file is not named after a ticket
The check SHALL fail for every path added under `e2e/` whose file or folder name holds a HEL ticket number.

#### Scenario: New spec named after a ticket
- **WHEN** a change adds `e2e/hel2305-thing.spec.ts`
- **THEN** the check fails and asks for a name by feature

### Requirement: A new loop over themes or sizes has a reason
The check SHALL fail for a loop over themes or sizes that newly applies to a browser test, unless a `// sweep: <reason>`
comment stands on or directly above it. A loop over themes alone SHALL pass for a test labelled `@colour`.

#### Scenario: Theme loop around a layout test
- **WHEN** a change adds a `@layout` test inside a loop over `["light", "dark"]` without a reason
- **THEN** the check fails and shows the comment that answers it

#### Scenario: Reason given
- **WHEN** the same loop carries `// sweep: ` and a reason
- **THEN** the check passes

### Requirement: A removed test names its survivor or says which behaviour is gone
The check SHALL fail for every browser, jest or backend test that the change removes, unless a `removed-tests.json` under
`openspec/changes/` that the change adds or edits names that test and gives exactly one answer: a survivor that exists
after the change with the deliberate fault that it caught, or a `behaviour removed` note that says what is gone. It SHALL
print every note it accepts, with the removed test and its file, also when it passes. It SHALL NOT judge whether a note
is true.

#### Scenario: Removal without an answer
- **WHEN** a change deletes a test and names no survivor and gives no note
- **THEN** the check fails, prints both entries to fill in, and says which subjects need the owner's yes with either

#### Scenario: Behaviour removed
- **WHEN** an entry names the removed test with `"behaviour removed": "the CSV export button was deleted"`
- **THEN** the check passes and prints the test, its file and that text

#### Scenario: Empty note
- **WHEN** the note is missing its text, blank, of invisible characters only, or still the placeholder
- **THEN** the check fails

#### Scenario: Both answers or neither
- **WHEN** an entry has a survivor and a note, or neither
- **THEN** the check fails, and the removed test still has no answer

#### Scenario: Test retitled and edited in place
- **WHEN** a test's title and body both change in one file, and 85% of the lines of both versions are shared, or half are
  shared and either 85% of the old lines are kept or 80% of the title words match (only the title way, for a body of
  three lines or fewer)
- **THEN** the two are one test, and the check prints a note with both titles

#### Scenario: Test replaced by a different check
- **WHEN** a change removes a test and adds one in the same file that is less alike than that
- **THEN** the removed test needs a survivor

#### Scenario: Deleted test file that the reader can't read tests from
- **WHEN** a change deletes a file with a test name in which no test is recognised
- **THEN** the whole file counts as one removed test

#### Scenario: Survivor that does not exist
- **WHEN** an entry names a survivor that is not in the changed tree, or that the change also removes
- **THEN** the check fails and names the entry

#### Scenario: Skipped survivor
- **WHEN** an entry names a survivor that is skipped, fixme'd or ignored
- **THEN** the check fails and says so

#### Scenario: Unreadable file
- **WHEN** a changed test file can't be parsed on the head side
- **THEN** the check fails and names it; on the base side it warns and reads the file as holding no test
