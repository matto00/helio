#!/usr/bin/env python3
"""usage: analyze.py. Reads the timed runs beside this file. A class's end is its JUnit XML's mtime; its duration is the time
since the previous class ended in the same test JVM (JVM start for the first one); setup = duration - test time. Test classes
run one at a time per JVM, grouped by floorMod(String.hashCode, 2) as build.sbt groups them without sharding."""
import glob, os, re, statistics as st, sys

M = os.path.dirname(os.path.abspath(__file__))
TRIAL = f'{M}/../trial/per-class.tsv'
DB = {l.split('\t')[0] for l in open(TRIAL).read().splitlines()[1:] if l.split('\t')[1] == '1'}
OPTED_OUT = {l.split('\t')[0] for l in open(f'{M}/../census/table.tsv') if l.split('\t')[4] != 'eligible'}


def java_hash(s):
    h = 0
    for c in s:
        h = (31 * h + ord(c)) & 0xFFFFFFFF
    return h - (1 << 32) if h & 0x80000000 else h


def load(run):
    d = f'{M}/{run}'
    suites = {}
    for f in glob.glob(f'{d}/junit/*.xml'):
        text = open(f).read()
        name = re.search(r'<testsuite [^>]*\bname="([^"]+)"', text)[1]
        cases = re.findall(r'<testcase [^>]*?name="([^"]*)" time="([\d.]+)"', text)
        suites[name] = dict(end=os.stat(f).st_mtime, test=sum(float(t) for _, t in cases), n=len(cases), cases=cases)
    samples = [l.split('\t') for l in open(f'{d}/samples.tsv').read().splitlines()]
    starts = sorted({(x[2], float(x[3])) for x in samples if x[0] == 'jvm' and x[4] == 'mine'}, key=lambda p: p[1])
    groups = [sorted((n for n in suites if java_hash(n) % 2 == g), key=lambda n: suites[n]['end']) for g in (0, 1)]
    groups = [g for g in groups if g]
    assert len(starts) == len(groups), (run, starts, len(groups))
    mean_start = sum(s for _, s in starts) / len(starts)  # the two totals need only the sum of the starts
    for g in groups:
        prev = mean_start
        for n in g:
            suites[n]['setup'] = suites[n]['end'] - prev - suites[n]['test']
            prev = suites[n]['end']
    wall = dict(x.split('=') for x in open(f'{d}/wall.txt').read().split() if '=' in x)
    tmp = [int(x[2]) for x in samples if x[0] == 'tmp']
    prepared = [int(x[3]) for x in samples if x[0] == 'prepared']
    span = max(s['end'] for s in suites.values()) - starts[0][1]
    return dict(suites=suites, wall=float(wall['end']) - float(wall['start']), rc=wall['rc'], span=span,
                tmp=(max(tmp) - tmp[0]) / 1e6, prepared=max(prepared, default=0) / 1e6)


PREFIX = sys.argv[1] if len(sys.argv) > 1 else ''  # '' = the first set, 'q-' = the set with equal background load
RUNS = [f'{PREFIX}today1', f'{PREFIX}new1', f'{PREFIX}today2', f'{PREFIX}new2']
data = {r: load(r) for r in RUNS}
names = sorted(data[RUNS[0]]['suites'])
assert all(sorted(data[r]['suites']) == names for r in RUNS)
db = [n for n in names if n in DB]
copied = [n for n in db if n not in OPTED_OUT]
print(f'classes {len(names)}, with a database {len(db)}, of those on a copy {len(copied)}, opted out {len(db) - len(copied)}; '
      f'tests per run {[sum(s["n"] for s in data[r]["suites"].values()) for r in RUNS]}')


def total(r, keys, k):
    return sum(data[r]['suites'][n][k] for n in keys)


print('\n| run | rc | setup all (s) | setup db classes (s) | setup classes on a copy (s) | median setup, copy classes (s) | test time all (s) | setup + test (s) | test JVM span (s) | sbt wall (s) | /tmp peak delta (MB) | prepared folder (MB) |')
print('|' + '---|' * 12)
for r in RUNS:
    s = data[r]
    print(f"| {r} | {s['rc']} | {total(r, names, 'setup'):.1f} | {total(r, db, 'setup'):.1f} | {total(r, copied, 'setup'):.1f} | "
          f"{st.median(s['suites'][n]['setup'] for n in copied):.2f} | {total(r, names, 'test'):.1f} | "
          f"{total(r, names, 'setup') + total(r, names, 'test'):.1f} | {s['span']:.1f} | {s['wall']:.1f} | {s['tmp']:.0f} | {s['prepared']:.1f} |")


def mean(mode, f):
    return st.mean(f(f'{PREFIX}{mode}{i}') for i in (1, 2))


def line(label, f):
    a, b = mean('today', f), mean('new', f)
    pairs = ', '.join(f"{100 * (f(f'{PREFIX}today{i}') - f(f'{PREFIX}new{i}')) / f(f'{PREFIX}today{i}'):.1f}%" for i in (1, 2))
    print(f'| {label} | {a:.1f} | {b:.1f} | {a - b:.1f} | {100 * (a - b) / a:.1f}% | {pairs} |')


print('\n| mean of two runs | today (s) | new (s) | saved (s) | saved | per pair |\n|---|---|---|---|---|---|')
line('setup, database classes', lambda r: total(r, db, 'setup'))
line('setup, classes on a copy', lambda r: total(r, copied, 'setup'))
line('setup, all classes', lambda r: total(r, names, 'setup'))
line('test time, all classes', lambda r: total(r, names, 'test'))
line('net: setup + test, all classes', lambda r: total(r, names, 'setup') + total(r, names, 'test'))
line('test JVM span (the slower one)', lambda r: data[r]['span'])
line('sbt wall', lambda r: data[r]['wall'])
net = mean('today', lambda r: total(r, names, 'setup') + total(r, names, 'test')) - mean('new', lambda r: total(r, names, 'setup') + total(r, names, 'test'))
print(f"\nnet as a share of the database classes' setup today: {100 * net / mean('today', lambda r: total(r, db, 'setup')):.1f}%")
delta = sorted((mean('new', lambda r: data[r]['suites'][n]['test']) - mean('today', lambda r: data[r]['suites'][n]['test']), n.split('.')[-1]) for n in names)
print('largest test-time rises:', [(n, round(d, 2)) for d, n in delta[-6:]])
print('largest test-time falls:', [(n, round(d, 2)) for d, n in delta[:6]])
print(f'median test-time change per copy class: {st.median(mean("new", lambda r: data[r]["suites"][n]["test"]) - mean("today", lambda r: data[r]["suites"][n]["test"]) for n in copied):.3f} s')

print('\n## DraftPreviewHeapSpec alone\n\n| run | rc | setup incl. JVM start (s) | test time (s) | per test (s) |\n|---|---|---|---|---|')
for i in (1, 2, 3):
    for mode in ('today', 'new'):
        r = load(f'heap-{mode}{i}')
        (s,) = r['suites'].values()
        print(f"| heap-{mode}{i} | {r['rc']} | {s['setup']:.1f} | {s['test']:.1f} | {' '.join(f'{float(t):.1f}' for _, t in s['cases'])} |")
for mode in ('today', 'new'):
    values = [next(iter(load(f'heap-{mode}{i}')['suites'].values()))['test'] for i in (1, 2, 3)]
    print(f'{mode}: test time mean {st.mean(values):.1f} s, range {min(values):.1f} to {max(values):.1f}')
