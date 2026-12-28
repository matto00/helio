#!/usr/bin/env python3
"""usage: optout.py <census-dir> <out-EmptyClusterList.scala> <out-files.txt>. Every file with a non-eligible census server, plus the
env-gated files that the census never saw start and that were read and found to use Postgres only as an external SQL source."""
import collections, os, sys
S, OUT, FILES = sys.argv[1], sys.argv[2], sys.argv[3]
READ = {'com/helio/domain/connectors/SqlReadHeapSpec.scala', 'com/helio/domain/engine/SourceRowsAfterHeapSpec.scala',
        'com/helio/domain/engine/SourceRowsConcurrentHeapSpec.scala', 'com/helio/domain/engine/SourceRowsWorkloadSpec.scala'}
MIXED = {'com/helio/infrastructure/persistence/V98PipelineRootsGuardSpec.scala':
         'its two other starts migrate in one go as the superuser; only the bracket-role test needs an empty cluster'}
verdicts = collections.defaultdict(set)
for l in open(f'{S}/table.tsv'):
    suite, site, file, line, verdict = l.split('\t')[:5]
    if verdict != 'eligible': verdicts[os.path.dirname(site.replace('.', '/')) + '/' + file].add(verdict)
order = [('staged', 'TestsAMigration'), ('other-role-or-db', 'OtherRoleOrDatabase'), ('never-migrates', 'NoHelioSchema'), ('changes-before-migration', 'ChangesBeforeMigration')]
entries = {p: next(name for v, name in order if v in vs) for p, vs in verdicts.items()}
for p in READ: entries[p] = 'NoHelioSchema'
with open(OUT, 'w') as o:
    o.write('''package com.helio.testkit

import com.helio.testkit.EmptyClusterGuard.Entry

/** HEL-2301: the files that start an EMPTY cluster (`startEmpty`) and why. Everything else gets a copy of the
 *  prepared, fully migrated one. A class may use the copy only if the first thing done to its cluster is a
 *  complete migration of database `postgres` by user `postgres`, in one go. */
object EmptyClusterList {

  private val TestsAMigration     = "tests a migration: stops at a chosen version first"
  private val OtherRoleOrDatabase = "migrates as another role or into another database"
  private val NoHelioSchema       = "needs a server without Helio's schema"

  private def persistence(name: String) = s"com/helio/infrastructure/persistence/$name.scala"
  private def connectors(name: String)  = s"com/helio/domain/connectors/$name.scala"

  val files: Map[String, Entry] = Map(
''')
    lines = []
    for p, reason in sorted(entries.items(), key=lambda e: (e[1], e[0])):
        if p.startswith('com/helio/infrastructure/persistence/'): key = f'persistence("{p[len("com/helio/infrastructure/persistence/"):-6]}")'
        elif p.startswith('com/helio/domain/connectors/'): key = f'connectors("{p[len("com/helio/domain/connectors/"):-6]}")'
        else: key = f'"{p}"'
        extra = f', alsoCopies = Some("{MIXED[p]}")' if p in MIXED else ''
        lines.append(f'    {key} -> Entry({reason}{extra})')
    o.write(',\n'.join(lines) + '\n  )\n')
    o.write('''
  /** Support files that stage a migration on a database another file starts. */
  val startedBy: Map[String, Seq[String]] = Map(
    persistence("FlywayNonSuperuserSetup") -> Seq(persistence("FlywayNonSuperuserMigrationSpec"))
  )
}
''')
open(FILES, 'w').writelines(p + '\n' for p in sorted(entries))
print(len(entries), 'files'); print(collections.Counter(entries.values()))
