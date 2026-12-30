## REMOVED Requirements

### Requirement: The release script needs a green nightly result for the exact commit

**Reason**: The `rc/` pull request runs the same nightly copies and every other test on the exact files, so a second gate
would test the same thing twice.
**Migration**: See `release-candidate-gate`. The nightly run and its tickets stay.

### Requirement: One override for an urgent fix

**Reason**: Replaced by the override of `release-candidate-gate`.
**Migration**: Use `SKIP_RC_CHECK="<reason>"` instead of `SKIP_NIGHTLY_CHECK`.
