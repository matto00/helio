// HEL-604: the example delivery shown on a webhook source. It carries a placeholder, never a token; the placeholder has nothing around
// it, so pasting a token over it leaves a well-formed header.

export const TOKEN_PLACEHOLDER = "YOUR_TOKEN";

/** One sample row, nested under the source's row path when it has one. */
function sampleBody(rootSelector: string | undefined): string {
  const rows: unknown = [{ sku: "A-1", qty: 2 }];
  const body = (rootSelector?.split(".") ?? []).reduceRight<unknown>(
    (inner, segment) => ({ [segment]: inner }),
    rows,
  );
  return JSON.stringify(body);
}

export function exampleRequest(url: string, rootSelector?: string): string {
  // Single-quoted for the shell: an apostrophe in a row path name is closed, escaped and reopened.
  const body = sampleBody(rootSelector).replace(/'/g, "'\\''");
  return [
    `curl -X POST "${url}" \\`,
    `  -H "Authorization: Bearer ${TOKEN_PLACEHOLDER}" \\`,
    `  -H "Content-Type: application/json" \\`,
    `  -d '${body}'`,
  ].join("\n");
}
