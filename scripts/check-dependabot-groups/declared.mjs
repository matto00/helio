// Declared dependency families and independents (moved verbatim from check-dependabot-groups.mjs).

// ---------------------------------------------------------------------------
// Declared families and independents (openspec .../design.md Decision 1)
// ---------------------------------------------------------------------------

export const DECLARED_FAMILIES = [
  {
    name: "echarts",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["echarts", "echarts-for-react"],
  },
  {
    name: "redux",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["@reduxjs/toolkit", "react-redux"],
  },
  {
    name: "markdown",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["react-markdown", "remark-gfm"],
  },
  // The root also depends on react-markdown. One block covers both directories,
  // so both copies move in one PR. A family of one is intended: do not delete it.
  { name: "markdown", ecosystem: "npm", directory: "/", members: ["react-markdown"] },
  {
    name: "react",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["react", "react-dom", "@types/react", "@types/react-dom"],
  },
  // The SDK declares zod as a peer and helio-mcp hands zod schemas to `registerTool`.
  {
    name: "mcp-sdk",
    ecosystem: "npm",
    directory: "/helio-mcp",
    members: ["@modelcontextprotocol/sdk", "zod"],
  },
];

// A package here is a judgement ("no manifest sibling it can skew against"),
// not an oversight, which is what distinguishes it from a coverage failure.
export const DECLARED_INDEPENDENT = [
  { ecosystem: "npm", directory: "/frontend", packages: ["react-grid-layout"] },
  { ecosystem: "npm", directory: "/frontend", packages: ["react-router-dom"] },
  { ecosystem: "npm", directory: "/frontend", packages: ["axios"] },
  { ecosystem: "npm", directory: "/frontend", packages: ["lucide-react"] },
  { ecosystem: "npm", directory: "/frontend", packages: ["qrcode.react"] },
  { ecosystem: "npm", directory: "/frontend", packages: ["tslib"] },
  // HEL-1709: helio-mcp's HTTP entry declares these three directly, but each is also a dependency of
  // @modelcontextprotocol/sdk, which pins a compatible range of its own; they do not co-version
  // with each other or with the SDK/zod group, so a lone bump is safe (CI typechecks and tests it).
  { ecosystem: "npm", directory: "/helio-mcp", packages: ["express"] },
  { ecosystem: "npm", directory: "/helio-mcp", packages: ["cors"] },
  { ecosystem: "npm", directory: "/helio-mcp", packages: ["express-rate-limit"] },
];
