## Standing Constraints

No standing constraints recorded yet.

## 1. Red first (driver rule C12)

- [x] 1.1 Write the failing specs and tests of group 4 (except the 4.5 guard); commit the verbatim red output as .txt before implementation

## 2. Backend

- [x] 2.1 Add `ConnectorHeaders.validate` in domain/connectors (D1 rules, D2 reserved names, Content-Type must parse)
- [x] 2.2 Call it from `ConnectorEntityService.create` and `update` before any write; `400` names the header, never the value
- [x] 2.3 Make `ConnectorAuthShape.read` lenient for `defaultHeaders` (D4)
- [x] 2.4 Merge connector and source headers case-insensitively in `RestRequestComposer.composeRequest` (D2a)
- [x] 2.5 Apply the D3 Content-Type precedence as the entity content type; strip only the connector default `Content-Type`

## 3. Frontend

- [x] 3.1 Add `defaultHeaders?: Record<string, string>` to `ConnectorConfig` (types/connector.ts)
- [x] 3.2 Add the optional `rowError` prop to `KeyValueListField` (source forms unchanged)
- [x] 3.3 Add `ConnectorAdvancedSection` (D6) with a `rowError` mirroring D1/D2
- [x] 3.4 Use it in `CreateConnectorModal` (create sends `config.defaultHeaders` when non-empty)
- [x] 3.5 Use it in `EditConnectorModal` (config sent only when headers changed, auth shape kept, D6)

## 4. Tests

- [x] 4.1 `ConnectorHeaders` unit spec: every D1/D2 rule, including CR/LF, NUL, count, length, duplicates, reserved names, value trimming
- [x] 4.2 Service/route spec: create and update refusals write nothing; valid headers read back via GET
- [x] 4.3 `ConnectorAuthShape` read-back spec of existing row shapes (no key, `{}`, numeric value, `null`, non-object)
- [x] 4.4 Driver spec: D2a merge (one header, source value), D3 precedence (bodyContentType, connector default, unparseable legacy default, fallback), no-body request has no connector Content-Type, a GET source with an unparseable source Content-Type header still builds as before, credential wins, no-header connector request unchanged
- [x] 4.5 GUARD (not red): a token in a custom header echoed by a failing connection test is `[redacted]`; mutation-checked
- [x] 4.6 Route-level done-when spec against an in-process Linear-style stub (D8): Content-Type POST leg, preflight GET leg, no-header stub control (the whole spec is a guard, green on main)
- [x] 4.7 Jest: `ConnectorAdvancedSection` collapsed by default, keyboard, add/remove rows, duplicate and rule errors
- [x] 4.8 Jest: Create and Edit modals send the right request; Edit keeps the auth shape; a rename alone sends no config; blank rows ignored; a stored non-string entry is not shown
- [x] 4.9 Jest: `KeyValueListField` without `rowError` still shows the old duplicate hint
- [x] 4.10 Playwright spec (`https://*.invalid` base URL): Advanced section in both themes and at phone width; create and edit store headers

## 5. Docs

- [x] 5.1 helio-api-contract skill: new `400`s, header rules, precedence (own bullet; additive)
- [x] 5.2 Connectors README: `defaultHeaders` validation and Content-Type precedence (own section; additive)
