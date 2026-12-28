// Fixtures and assertions for check-dependabot-groups.selftest.mjs.
import { checkDependabotGroups } from "../check-dependabot-groups.mjs";

export const FAMILIES = [
  {
    name: "fortawesome",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["@fortawesome/fontawesome-svg-core", "@fortawesome/free-solid-svg-icons"],
  },
  {
    name: "react",
    ecosystem: "npm",
    directory: "/frontend",
    members: ["react", "react-dom", "@types/react"],
  },
];

export const INDEPENDENTS = [{ ecosystem: "npm", directory: "/frontend", packages: ["axios"] }];

export const MANIFEST = {
  dependencies: {
    "@fortawesome/fontawesome-svg-core": "^7.2.0",
    "@fortawesome/free-solid-svg-icons": "^7.2.0",
    react: "^19.1.1",
    "react-dom": "^19.1.1",
    axios: "^1.18.0",
  },
  devDependencies: { "@types/react": "^19.0.0", typescript: "^5.9.3" },
};

export const manifests = (manifest = MANIFEST) => ({ "npm:/frontend": manifest });

export const FORTAWESOME_GROUP = `      fortawesome:
        patterns:
          - "@fortawesome/fontawesome-svg-core"
          - "@fortawesome/free-solid-svg-icons"
`;
export const REACT_GROUP = `      react:
        patterns:
          - "react"
          - "react-dom"
          - "@types/react*"
`;

/** A patch-and-minor bundle. */
export function bundle({
  name = "npm-minor-patch",
  exclude = ["@fortawesome/*", "react", "react-dom", "@types/react*"],
  types = '["minor", "patch"]',
} = {}) {
  const lines = [`      ${name}:`, `        patterns: ["*"]`];
  if (exclude.length > 0) {
    lines.push("        exclude-patterns:", ...exclude.map((p) => `          - "${p}"`));
  }
  if (types) lines.push(`        update-types: ${types}`);
  return lines.join("\n") + "\n";
}

export const GOOD = FORTAWESOME_GROUP + REACT_GROUP + bundle();

export function npmBlock(groupsYaml, where = 'directory: "/frontend"', extra = "") {
  return `  - package-ecosystem: "npm"
    ${where}
    schedule:
      interval: "weekly"
    open-pull-requests-limit: 15
    labels: ["dependencies"]
${extra}    groups:
${groupsYaml}`;
}

export const file = (...blocks) => `version: 2\nupdates:\n${blocks.join("")}`;
export const config = (groupsYaml) => file(npmBlock(groupsYaml));

export const otherBlock = (ecosystem, groupsYaml) => `  - package-ecosystem: "${ecosystem}"
    directory: "/x"
    schedule:
      interval: "weekly"
    groups:
${groupsYaml}`;

export const args = (configText, over = {}) => ({
  configText,
  manifests: manifests(),
  families: FAMILIES,
  independents: INDEPENDENTS,
  ecosystems: [],
  ...over,
});

export const results = { passed: 0, failed: 0 };

function record(name, ok, detail) {
  results[ok ? "passed" : "failed"]++;
  console.log(`  ${ok ? "PASS" : "FAIL"}  ${name}`);
  if (!ok) console.log(`        ${detail}`);
}

export function expectFailure(name, input, reasonPattern) {
  const { errors } = checkDependabotGroups(input);
  record(
    name,
    errors.some((e) => reasonPattern.test(e)),
    `expected an error matching ${reasonPattern}; got: ${errors.length === 0 ? "(no errors — check passed)" : errors.join(" | ")}`,
  );
}

export function expectPass(name, input) {
  const { errors } = checkDependabotGroups(input);
  record(name, errors.length === 0, `expected no errors; got: ${errors.join(" | ")}`);
}
