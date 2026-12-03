// Case group of the credential-surface guard self-test (moved verbatim from the entry).
import { chmodSync, mkdirSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import {
  isRoot,
  skip,
  removeHel993McpUnreadableFile,
  removeHel993ImportGraphFiles,
  removeHel993CredentialPropFile,
  removeHel993BfsFiles,
  removeHel993LockedDir,
  removeHel993MutatedEntryScript,
  runScript,
  check,
  runMutatedScript,
} from "./harness.mjs";
import {
  mcpRoot,
  mcpMovedRoot,
  hel993McpUnreadableFile,
  hel993ImporterFile,
  hel993ReexportFile,
  hel993CredentialPropFile,
  hel993BfsImporterFile,
  hel993BfsUnreadableFile,
  hel993LockedDir,
  hel993LockedDirFile,
  hel993MutatedEntryScriptPath,
} from "./paths.mjs";

export function runHel993Cases() {
  // ── HEL-993 case 1: a file the gate cannot read is never counted as
  //    scanned (tasks.md 2.1, spec "A scanned file cannot be read"). ───────
  if (isRoot) {
    skip(
      "unreadable mcp file fails the gate",
      "running as root; chmod 000 does not deny root reads",
    );
  } else {
    console.log("case: baseline is green before planting an unreadable mcp file");
    const unreadableBaseline = runScript();
    check("baseline exits 0", unreadableBaseline.status === 0, unreadableBaseline.stderr);

    console.log("case: planted credential-shaped literal under helio-mcp/, chmod 000 -> FAIL");
    writeFileSync(
      hel993McpUnreadableFile,
      'export const HEL993_SELFTEST_TOKEN = "helio_pat_' + "b".repeat(64) + '";\n',
    );
    chmodSync(hel993McpUnreadableFile, 0o000);
    const unreadableRed = runScript();
    check(
      "unreadable planted file fails the gate (never reported as scanned)",
      unreadableRed.status === 1,
      unreadableRed.stderr,
    );
    check(
      "failure names the unreadable file and 'cannot read file'",
      unreadableRed.stderr.includes(".hel993-unreadable-secret.ts") &&
        unreadableRed.stderr.includes("cannot read file"),
      unreadableRed.stderr,
    );

    console.log("case: restoring mode and removing the unreadable file -> PASS");
    removeHel993McpUnreadableFile();
    const unreadableGreen = runScript();
    check("gate passes again after removal", unreadableGreen.status === 0, unreadableGreen.stderr);
  }

  // ── HEL-993 case 2: an unlistable directory fails the gate, and (since
  //    this directory's single file is the only content) also exercises
  //    "every file of a surface is unreadable" without masking the access
  //    error behind a bare vacuity report (tasks.md 1.4/1.5/2.6). ─────────
  if (isRoot) {
    skip(
      "unlistable directory fails the gate",
      "running as root; chmod 000 does not deny root directory listing",
    );
  } else {
    console.log("case: baseline is green before planting an unlistable directory");
    const lockedDirBaseline = runScript();
    check("baseline exits 0", lockedDirBaseline.status === 0, lockedDirBaseline.stderr);

    console.log("case: planted unlistable directory under the assistant surface -> FAIL");
    mkdirSync(hel993LockedDir, { recursive: true });
    writeFileSync(hel993LockedDirFile, "// hel993 selftest locked-dir placeholder\n");
    chmodSync(hel993LockedDir, 0o000);
    const lockedDirRed = runScript();
    check("unlistable directory fails the gate", lockedDirRed.status === 1, lockedDirRed.stderr);
    check(
      "failure names the directory and 'cannot list directory'",
      lockedDirRed.stderr.includes(".hel993-locked-dir") &&
        lockedDirRed.stderr.includes("cannot list directory"),
      lockedDirRed.stderr,
    );

    console.log("case: restoring mode and removing the locked directory -> PASS");
    removeHel993LockedDir();
    const lockedDirGreen = runScript();
    check("gate passes again after removal", lockedDirGreen.status === 0, lockedDirGreen.stderr);
  }

  // ── HEL-993 case 3: "every file of a surface is unreadable" reports the
  //    access errors, not a bare VACUOUS SURFACE line (tasks.md 1.5, spec
  //    "Every file of a surface is unreadable"). Renames helio-mcp/ aside
  //    and replaces it with a single-file directory whose only file is
  //    unreadable, so the surface's readable-file count drops to zero AND
  //    the access error fires — proving access errors are reported BEFORE,
  //    not instead of, the vacuity line. ────────────────────────────────
  if (isRoot) {
    skip(
      "every-file-unreadable surface names access errors, not bare vacuity",
      "running as root; chmod 000 does not deny root reads",
    );
  } else {
    console.log(
      "case: baseline is green before replacing helio-mcp/ with an all-unreadable stand-in",
    );
    const allUnreadableBaseline = runScript();
    check("baseline exits 0", allUnreadableBaseline.status === 0, allUnreadableBaseline.stderr);

    console.log(
      "case: helio-mcp/ replaced by a directory with one unreadable file -> FAIL (access, not bare vacuity)",
    );
    renameSync(mcpRoot, mcpMovedRoot);
    mkdirSync(mcpRoot, { recursive: true });
    const onlyFile = join(mcpRoot, ".hel993-only-file.ts");
    writeFileSync(onlyFile, "// hel993 selftest: sole file of a stand-in mcp surface\n");
    chmodSync(onlyFile, 0o000);
    const allUnreadableRed = runScript();
    check(
      "surface whose only file is unreadable fails the gate",
      allUnreadableRed.status === 1,
      allUnreadableRed.stderr,
    );
    check(
      "failure names the unreadable file AND still reports VACUOUS SURFACE, access before vacuity",
      allUnreadableRed.stderr.includes(".hel993-only-file.ts") &&
        allUnreadableRed.stderr.includes("cannot read file") &&
        allUnreadableRed.stderr.includes("VACUOUS SURFACE") &&
        allUnreadableRed.stderr.indexOf("cannot read file") <
          allUnreadableRed.stderr.indexOf("VACUOUS SURFACE"),
      allUnreadableRed.stderr,
    );

    console.log("case: restoring helio-mcp/ -> PASS");
    chmodSync(onlyFile, 0o644);
    rmSync(mcpRoot, { recursive: true, force: true });
    renameSync(mcpMovedRoot, mcpRoot);
    const allUnreadableGreen = runScript();
    check(
      "gate passes again after restoring helio-mcp/",
      allUnreadableGreen.status === 0,
      allUnreadableGreen.stderr,
    );
  }

  // ── HEL-993 case 4: the assistant-surface `importGraph` check is genuinely
  //    live, including transitively through a second planted module (tasks.md
  //    2.3, spec "The self-test proves the import-graph check is live"). ───
  console.log("case: baseline is green before planting a transitive banned-import chain");
  const importGraphBaseline = runScript();
  check("baseline exits 0", importGraphBaseline.status === 0, importGraphBaseline.stderr);

  console.log(
    "case: planted assistant-surface module transitively importing ConnectorCredentialField -> FAIL",
  );
  writeFileSync(
    hel993ReexportFile,
    'export { ConnectorCredentialField } from "../connectors/ui/ConnectorCredentialField";\n',
  );
  writeFileSync(hel993ImporterFile, 'import "./.hel993-reexport";\n');
  const importGraphRed = runScript();
  check(
    "transitive banned import fails the gate",
    importGraphRed.status === 1,
    importGraphRed.stderr,
  );
  check(
    "failure names the importer file and the banned module and chain",
    importGraphRed.stderr.includes(".hel993-importer.ts") &&
      importGraphRed.stderr.includes("ConnectorCredentialField") &&
      importGraphRed.stderr.includes("transitively imports banned module"),
    importGraphRed.stderr,
  );

  console.log("case: removing the planted import-graph chain -> PASS");
  removeHel993ImportGraphFiles();
  const importGraphGreen = runScript();
  check("gate passes again after removal", importGraphGreen.status === 0, importGraphGreen.stderr);

  // ── HEL-993 case 5: the assistant-surface `credentialProp` check is
  //    genuinely live (tasks.md 2.4, spec "The self-test proves the
  //    credential-property check is live"). ────────────────────────────
  console.log("case: baseline is green before planting a 'credential' property");
  const credentialPropBaseline = runScript();
  check("baseline exits 0", credentialPropBaseline.status === 0, credentialPropBaseline.stderr);

  console.log("case: planted assistant-surface module declaring a 'credential' property -> FAIL");
  writeFileSync(
    hel993CredentialPropFile,
    "export interface Hel993Selftest {\n  credential?: string;\n}\n",
  );
  const credentialPropRed = runScript();
  check(
    "planted 'credential' property fails the gate",
    credentialPropRed.status === 1,
    credentialPropRed.stderr,
  );
  check(
    "failure names the file, line, and 'credential'",
    credentialPropRed.stderr.includes(".hel993-credential-prop.ts:2") &&
      credentialPropRed.stderr.includes('literally named "credential"'),
    credentialPropRed.stderr,
  );

  console.log("case: removing the planted 'credential' property module -> PASS");
  removeHel993CredentialPropFile();
  const credentialPropGreen = runScript();
  check(
    "gate passes again after removal",
    credentialPropGreen.status === 0,
    credentialPropGreen.stderr,
  );

  // ── HEL-993 case 6: an unreadable module reached through the import-graph
  //    BFS fails the walk (tasks.md 2.5, spec "The self-test proves an
  //    unreadable imported module fails the walk"). Independent catch site
  //    from case 1 above — a mutation of one must not mask the other. ────
  if (isRoot) {
    skip(
      "unreadable imported module fails the import-graph walk",
      "running as root; chmod 000 does not deny root reads",
    );
  } else {
    console.log("case: baseline is green before planting a BFS-unreadable imported module");
    const bfsBaseline = runScript();
    check("baseline exits 0", bfsBaseline.status === 0, bfsBaseline.stderr);

    console.log(
      "case: planted assistant-surface module importing an unreadable module -> FAIL (incomplete walk)",
    );
    writeFileSync(hel993BfsUnreadableFile, "// hel993 selftest: BFS-unreadable imported module\n");
    chmodSync(hel993BfsUnreadableFile, 0o000);
    writeFileSync(hel993BfsImporterFile, 'import "../../shared/.hel993-bfs-unreadable";\n');
    const bfsRed = runScript();
    check("unreadable imported module fails the gate", bfsRed.status === 1, bfsRed.stderr);
    check(
      "failure names the unreadable imported module and the import-graph walk",
      bfsRed.stderr.includes(".hel993-bfs-unreadable.ts") &&
        bfsRed.stderr.includes("import-graph walk"),
      bfsRed.stderr,
    );

    console.log("case: restoring mode and removing the BFS files -> PASS");
    removeHel993BfsFiles();
    const bfsGreen = runScript();
    check("gate passes again after removal", bfsGreen.status === 0, bfsGreen.stderr);
  }

  // ── HEL-993 case 7: the entry guard cannot produce a silent zero-exit
  //    no-op (tasks.md 2.2, spec "The entry comparison is false while the
  //    module is the process entry"). No injection hook exists in the
  //    shipped gate by design, so — following the same convention as HEL-956
  //    case 4 above — this runs a MUTATED COPY, never the shipped file,
  //    with the strict entry comparison forced false. `runMutatedScript`'s
  //    exactly-once check means this can never silently degrade into
  //    running the unmodified script. ────────────────────────────────────
  console.log(
    "case: entry comparison forced false -> non-zero exit, not a silent zero exit (CR-entry)",
  );
  const entryGuardResult = runMutatedScript(
    "import.meta.url === pathToFileURL(entryRealPath).href",
    "false",
    hel993MutatedEntryScriptPath,
  );
  check(
    "forced-false entry comparison does not exit 0 silently",
    entryGuardResult.status !== 0,
    `status=${entryGuardResult.status} stdout=${entryGuardResult.stdout} stderr=${entryGuardResult.stderr}`,
  );
  check(
    "diagnostic states main() never ran",
    entryGuardResult.stderr.includes("main() never ran"),
    entryGuardResult.stderr,
  );
  removeHel993MutatedEntryScript();

  console.log("case: mutation harness with a no-op replacement (entry guard) -> still green");
  const entryGuardNoOp = runMutatedScript(
    "import.meta.url === pathToFileURL(entryRealPath).href",
    "import.meta.url === pathToFileURL(entryRealPath).href",
    hel993MutatedEntryScriptPath,
  );
  check("no-op-mutated copy still passes", entryGuardNoOp.status === 0, entryGuardNoOp.stderr);
  removeHel993MutatedEntryScript();
}
