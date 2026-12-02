## Context

`validateApiBaseUrl` (helio-mcp/src/config.ts, HEL-1917) refuses userinfo in two ways: the parsed `URL`'s
`username`/`password` (non-empty forms), and a raw-text scan `rawAuthority(raw.trim()).includes("@")` for the
empty form (`https://@h`), which `URL` reports as empty fields. `rawAuthority` mirrors the WHATWG special-scheme
authority: text after the first `:`, minus a leading run of `/` and `\`, up to the first `/`, `\`, `?` or `#`.

The WHATWG URL parser first (a) strips leading and trailing C0 control or space, and (b) removes every ASCII tab
or newline (U+0009, U+000A, U+000D) anywhere in the input. `rawAuthority` does (b) not at all, so in
`"https:/\t/@h"` the slash run ends at the tab and the authority scan stops at the second `/`, seeing `"\t"`.
Probe on main 0bccee9cf: all three ticket forms parse to `https://h/` with an empty username and load.

## Goals / Non-Goals

**Goals:** the raw `@` scan sees the same text the parser parses with respect to every character the parser
removes or normalizes before splitting the authority; the three ticket forms are refused in stdio and HTTP mode
with the existing message; every currently accepted form still loads.

**Non-Goals:** changing the error text; changing the returned base URL (it is still `stripTrailingSlashes(raw)`;
whether a tab inside an accepted path should be normalized or refused is a separate question, out of scope);
README changes (the rule text already says "not even an empty `@`"); any file other than config.ts and its two
test files.

## Decisions

### Decision 1: strip `[\t\n\r]` before the raw scan, inside `validateApiBaseUrl`

Compute `const parsedText = raw.trim().replace(/[\t\n\r]/g, "")` (name illustrative) and pass it to
`rawAuthority`. Inside `validateApiBaseUrl` rather than in `loadConfig`/`loadHttpConfig`, so both entry points get
it from the one shared function. The regex is exactly the parser's tab-or-newline set; it removes characters
only, so it can turn a value that loads today into a refusal only if the stripped text has an `@` in its
authority, which is exactly a value the parser reads as carrying userinfo (no false refusal of an accepted form:
`https://h/a@b` keeps its `@` in the path). Update `rawAuthority`'s doc comment to state that its input must
already have tab/newline removed.

Alternative rejected: compare `new URL(raw).href` against something. The serializer drops an empty userinfo, so
the parsed form cannot reveal it; the raw scan is the only signal.

### Decision 2: the other parser normalizations, each checked

The executor SHALL verify each claim below with a node probe on main (record the output) and pin the reachable
ones with tests:

- **Leading C0 control or space** (e.g. `"\u0001https://@h"`, `" https://@h"`): occurs before the scheme;
  `rawAuthority` starts after the first `:`, and a scheme has no `:` in it, so a leading run never shifts the
  scan. Test one leading-C0 form is refused.
- **Trailing C0 control or space** (e.g. `"https://@h\u0001"`): after the authority; scanning extra trailing
  characters can only add an `@`, never hide one. Test one trailing-C0 form is refused.
- **Backslash as slash** for special schemes: already handled (`[/\\]` in both the slash run and the end set).
  Test a mixed backslash-and-tab form, e.g. `"https:\\\t\\@h"`, is refused.
- **CR alone and CRLF** (`"https:\r//@h"`, `"https:/\r\n/@h"`): same class as Decision 1; test at least one.
- **Scheme case** (`HTTPS://@h`): already tested by HEL-1917.
- **Percent-encoded `@`** (`%40`) and **fullwidth `@`** (U+FF20) in the authority: not a userinfo delimiter
  (the parser splits only on a literal `@`); such a value either fails host parsing (refused as not an absolute
  URL) or has no userinfo. Probe and state the result; no test needed if it throws in host parsing.

If any probe contradicts a claim above, the executor stops and reports rather than improvising a broader rule.

### Decision 3: tests and mutations

Add the three ticket forms plus Decision 2's reachable forms to the existing `USERINFO_CASES` tables in both
`config.test.ts` and `httpConfig.test.ts` (they already assert the fixed message, the variable name, and no
echo). Mutations, recorded but not committed: (a) delete the strip -> the tab/newline cases go red; (b) strip
only `\t` -> the `\n`/`\r` cases go red. Red run on unchanged config.ts committed as `.txt` under the change
directory before the implementation edit.

## Risks / Trade-offs

- [The test table's `%j` titles contain control characters] -> jest prints them JSON-escaped; acceptable.
- [Missing CredentialSurfaceEnumerationSpec regression] -> no new occurrence of "credential" under helio-mcp/src;
  checked by grep in the gate step.
