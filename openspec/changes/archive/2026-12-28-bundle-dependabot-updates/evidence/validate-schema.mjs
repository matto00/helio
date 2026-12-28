// Validates .github/dependabot.yml against the SchemaStore schema. From the repo
// root (needs `npm ci` there and in frontend/):
//   curl -sS https://json.schemastore.org/dependabot-2.0.json -o /some/schema.json
//   node <this file> /some/schema.json
import { createRequire } from "node:module";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

const yaml = createRequire(resolve("package.json"))("js-yaml");
const Ajv = createRequire(resolve("frontend/package.json"))("ajv");

const schema = JSON.parse(readFileSync(process.argv[2], "utf8"));
const config = yaml.load(readFileSync(".github/dependabot.yml", "utf8"));
const validate = new Ajv({ strict: false, allErrors: true, validateFormats: false }).compile(schema);

console.log(`schema: ${schema.$id}`);
console.log(`.github/dependabot.yml valid: ${validate(config)}`);
for (const error of validate.errors ?? []) console.log(error.instancePath, error.message);

// A control: the validator must reject a group key that does not exist.
const broken = structuredClone(config);
broken.updates[0].groups.echarts["exclude-pattern"] = ["x"];
console.log(`control with a misspelled group key valid: ${validate(broken)}`);
process.exit(validate(config) ? 0 : 1);
