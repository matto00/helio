## Standing Constraints

## 1. Tests

- [x] 1.1 Unit: distinctive database/user/password in `RefinementPatchSetGateSpec`'s `sql(...)` fixture; assert host and TLS refusals omit them (case-insensitive), and the TLS refusal omits host and port
- [x] 1.2 Service: same values in `RefinementHostGateSpec.sqlRoot`; both sql cases assert the final `422` message omits them; TLS case also omits host:port
- [x] 1.3 HTTP: `RefinementWiredHostGateSpec.refine` takes patch-set and message params; add SQL host-refusal and TLS-refusal cases: `422`, zero SQL accepts, full body omits database/user/password (TLS case also host)
- [x] 1.4 Mutations M1-M4 per design D4 (in the `Sql(c)` branch of `refusal`): run the three specs per mutation, save `mutation-mN-*.txt`, check against D4's predicted red set, commit, revert
- [x] 1.5 Green: the three specs pass on unmutated code; record the run as `.txt` evidence
- [x] 1.6 If any absence check is red on unmutated code: fix the leak in `RefinementPatchSetGate` and record it as a finding
