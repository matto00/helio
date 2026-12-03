import { refuses, A, B, SYSTEM_USER_ID } from "./harness.mjs";

// --- refusals -------------------------------------------------------------------------------
refuses("empty input refused", [], "empty record set");
refuses("non-UUID id refused", [{ id: "not-a-uuid", email: A.email }], "non-UUID id");
refuses("SQL-shaped id refused", [{ id: `${A.id}' OR '1'='1`, email: A.email }], "non-UUID id");
refuses("system user id refused", [{ id: SYSTEM_USER_ID, email: A.email }], "system user");
refuses("duplicate id refused", [A, { id: A.id, email: B.email }], "duplicate recorded id");
refuses("duplicate email refused", [A, { id: B.id, email: A.email }], "duplicate recorded email");
refuses("quote in email refused", [{ id: A.id, email: "a'b@example.test" }], "plain address");
refuses("backslash in email refused", [{ id: A.id, email: "a\\b@example.test" }], "plain address");
refuses("whitespace in email refused", [{ id: A.id, email: "a b@example.test" }], "plain address");
refuses(
  "control char in email refused",
  [{ id: A.id, email: "a\nb@example.test" }],
  "plain address",
);
refuses("owner account refused", [{ id: A.id, email: "matt@helio.dev" }], "owner account");
refuses(
  "real-domain account refused",
  [{ id: A.id, email: "someone@gmail.com" }],
  "throwaway domains",
);
refuses(
  "lookalike domain refused",
  [{ id: A.id, email: "x@example.test.evil.io" }],
  "throwaway domains",
);
