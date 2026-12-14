// The one set of workspace object kinds every surface that shows objects to people uses (HEL-2041 D1).

export type ResourceKind =
  | "dashboard"
  | "pipeline"
  | "output"
  | "dataSource"
  | "panel"
  | "pipelineStep"
  | "connector";

const BY_WIRE: Record<string, ResourceKind> = {
  dashboard: "dashboard",
  pipeline: "pipeline",
  dataType: "output",
  output: "output",
  dataSource: "dataSource",
  panel: "panel",
  pipelineStep: "pipelineStep",
  connector: "connector",
};

/** Maps a wire kind (a `resourceType`, a patch-set target kind; `dataType` is an Output) to a kind, or `undefined`. */
export function kindFromWire(wire: unknown): ResourceKind | undefined {
  return typeof wire === "string" && Object.hasOwn(BY_WIRE, wire) ? BY_WIRE[wire] : undefined;
}

const NOUN: Record<ResourceKind, string> = {
  dashboard: "dashboard",
  pipeline: "pipeline",
  output: "Output",
  dataSource: "data source",
  panel: "panel",
  pipelineStep: "pipeline step",
  connector: "connector",
};

/** The singular noun for a kind ("dashboard", "Output", "data source"). */
export function kindNoun(kind: ResourceKind): string {
  return NOUN[kind];
}

/** The indefinite phrase for a kind ("a dashboard", "an Output"). */
export function typePhrase(kind: ResourceKind): string {
  const noun = NOUN[kind];
  return `${/^[AEIOU]/i.test(noun) ? "an" : "a"} ${noun}`;
}
