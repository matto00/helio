#!/usr/bin/env python3
"""usage: byfile.py <census-dir> <test-scala-root>. Joins the census table to every file that calls start(, and lists cancelled classes."""
import collections, glob, os, re, sys, xml.etree.ElementTree as ET
S, ROOT = sys.argv[1], sys.argv[2]
starts = {}
for d, _, fs in os.walk(ROOT):
    for f in fs:
        if not f.endswith('.scala'): continue
        p = os.path.join(d, f)
        lines = [n for n, l in enumerate(open(p), 1) if re.search(r'VerifiedEmbeddedPostgres\s*\.\s*start\(', l.split('//')[0])]
        if lines: starts[os.path.relpath(p, ROOT)] = lines
rows = [l.rstrip('\n').split('\t') for l in open(f'{S}/table.tsv')]
sites = collections.defaultdict(list)
for suite, site, file, line, verdict, calls, why, log in rows:
    sites[(os.path.dirname(site.replace('.', '/')), file)].append((int(line), verdict, suite))
print(f'# files calling start(: {len(starts)}; census servers: {len(rows)}')
matched = set()
with open(f'{S}/per-file.tsv', 'w') as o:
    o.write('file\tstart_lines\trecords\tverdicts_by_line\tclasses\n')
    for path in sorted(starts):
        key = (os.path.dirname(path), os.path.basename(path))
        recs = sites.get(key, [])
        matched.add(key)
        per = collections.defaultdict(set)
        for line, v, _ in recs: per[line].add(v)
        o.write(f"{path}\t{','.join(map(str, starts[path]))}\t{len(recs)}\t" + ';'.join(f"{l}={'+'.join(sorted(v))}" for l, v in sorted(per.items())) + f"\t{len({s for _, _, s in recs})}\n")
        missing = [l for l in starts[path] if not any(abs(l - r) <= 6 for r in per)]
        if not recs: print('NO-RECORD', path, starts[path])
        elif missing: print('LINE-WITHOUT-RECORD', path, 'start lines', starts[path], 'recorded', sorted(per))
        if len({v for vs in per.values() for v in vs} - {'eligible'}) and any('eligible' in vs for vs in per.values()): print('MIXED', path, dict(per))
for k in sites:
    if k not in matched: print('RECORD-WITHOUT-FILE', k)
print('# classes with cancelled tests')
suites = {}
for f in glob.glob(f'{S}/junit/*/*.xml'):
    r = ET.parse(f).getroot()
    cases = r.findall('testcase')
    suites[r.get('name')] = (len(cases), sum(1 for c in cases if c.find('skipped') is not None))
with open(f'{S}/tests-per-class.tsv', 'w') as o:
    for n, (t, s) in sorted(suites.items()): o.write(f'{n}\t{t}\t{s}\n')
recorded = {r[0] for r in rows}
print('# suites', len(suites), 'tests', sum(t for t, _ in suites.values()), 'skipped', sum(s for _, s in suites.values()), 'suites with a server', len(recorded))
for n, (t, s) in sorted(suites.items()):
    if s: print('CANCELLED', n, f'{s} of {t}', 'recorded' if n in recorded else 'NO-RECORD')
