# type-check-coverage Specification

## Purpose
Defines which TypeScript files are type checked and where. Jest compiles without judging types, so the separate type
checks have to cover every file that Jest compiles.

## Requirements

### Requirement: Every TypeScript file is covered by a separate type check
Every tracked `.ts` and `.tsx` file outside `openspec/`, test files, mocks and test setup included, SHALL be covered by at
least one of the separate type checks. An automated test SHALL fail and name the file when one is covered by none.

#### Scenario: A type error in a test file
- **WHEN** a commit contains only a test file with a type error
- **THEN** the commit hook refuses the commit at a type check step

#### Scenario: A TypeScript file outside every type check
- **WHEN** a TypeScript file is added at a path that no type check covers
- **THEN** the automated test fails and names that file

### Requirement: The type checks run in the commit hook and in CI
The commit hook and CI's required jobs SHALL both run every separate type check. An automated test SHALL fail when either
stops running one.

#### Scenario: A type check is dropped from the hook
- **WHEN** the line that runs one of the type checks is removed from the commit hook
- **THEN** the automated test fails

### Requirement: Jest compiles without type checking
The Jest suites SHALL compile each file on its own without judging types. The type checks SHALL refuse code that can't be
compiled that way.

#### Scenario: A type error does not fail Jest
- **WHEN** a test file contains a type error that has no effect at run time
- **THEN** Jest runs its tests normally and the separate type check fails
