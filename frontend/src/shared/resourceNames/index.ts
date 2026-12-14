// HEL-2041 -- the shared formatter that turns workspace object references and fields into plain words, so every surface
// that shows objects to people names them the same way and never prints a raw id. Framework-free: this core imports
// neither React nor Redux (`storeNameIndex.ts` is the only Redux-typed file and is imported separately).
//
// What HEL-2042 (proposal review screens) reuses: `NameIndex`, `createNameIndex`, `mergeNameIndexes`,
// `entriesFromToolResult`/`entriesFromProposal`/`entriesFromPatchSet`, `resourceLabel`, `kindNoun`, `kindFromWire`,
// `fieldLabel`, `isNoiseField`, `formatScalar`, `redactSecrets`, and `selectStoreNameIndex` (storeNameIndex.ts).
// HEL-2042 added the readers the review screens are built on: `isBookkeepingField`, `referenceKind`, `formatFieldValue`,
// `fieldPathLabel` (fields.ts), `summaryFields` and `changedFieldPaths` (summaryFields.ts).
export { entriesFromPatchSet, entriesFromProposal, entriesFromToolResult } from "./entries";
export {
  fieldLabel,
  fieldPathLabel,
  formatFieldValue,
  formatScalar,
  isBookkeepingField,
  isNoiseField,
  referenceKind,
} from "./fields";
export { looksLikeId, looksLikeRawId, scrubIdTokens } from "./ids";
export { kindFromWire, kindNoun, typePhrase, type ResourceKind } from "./kinds";
export { namedPhrase, resourceBareName, resourceLabel } from "./labels";
export {
  createNameIndex,
  EMPTY_NAME_INDEX,
  mergeNameIndexes,
  type NameEntry,
  type NameIndex,
} from "./nameIndex";
export { redactSecrets } from "./redactSecrets";
export {
  changedFieldPaths,
  summaryFields,
  type ChangedPath,
  type SummaryRow,
} from "./summaryFields";
