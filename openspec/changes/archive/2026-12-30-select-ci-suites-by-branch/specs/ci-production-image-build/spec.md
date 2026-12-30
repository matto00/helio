## MODIFIED Requirements

### Requirement: CI builds the production backend image
The CI workflow SHALL build the repository's root `Dockerfile` through its final stage on every pull request targeting
`main` that runs the backend suite (see `ci-suite-selection`; a change to the `Dockerfile` or the backend always does) and every push to `main` that does not reuse a pull-request result (see `ci-main-result-reuse`), using the same
build context as the deploy workflow, without authenticating to or pushing to any container registry.

#### Scenario: PR that breaks only the image build
- **WHEN** a pull request removes the `COPY backend/project/*.scala backend/project/` line from the `Dockerfile`
- **THEN** the image-build job fails at the dependency-resolution step and the PR's CI run does not pass

#### Scenario: PR with a buildable image
- **WHEN** a pull request leaves the image buildable
- **THEN** the image-build job succeeds and nothing is pushed to any registry
