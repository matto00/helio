#!/usr/bin/env python3
"""HEL-2301 census derivation. One row per server (= per start() call) from Postgres's own csvlog.
usage: derive.py <logs-dir> <migration-count> >> table.tsv ; pre-migration SELECTs go to <logs-dir>/../selects.txt"""
import csv, os, re, sys
csv.field_size_limit(10**9)
LOGS, TOTAL = sys.argv[1], int(sys.argv[2])
NEUTRAL = {'SET', 'SHOW', 'SELECT', 'BEGIN', 'COMMIT', 'ROLLBACK', 'RESET'}
HISTORY_DDL = re.compile(r'^(CREATE TABLE|ALTER TABLE|CREATE INDEX) .*"flyway_schema_history', re.S)

def statements(path):
    with open(path, newline='', errors='replace') as f:
        for r in csv.reader(f):
            m = r[13]
            if m.startswith('statement: '):
                sql = m[len('statement: '):]
            elif m.startswith('execute '):
                sql = m.split(': ', 1)[1]
            else:
                continue
            sql = re.sub(r'^(\s+|--[^\n]*\n|/\*.*?\*/)+', '', sql, flags=re.S)
            yield r[1], r[2], r[5], sql, r[14]

def one(sql):
    return ' '.join(sql.split())[:160]

selects = set()
for name in sorted(os.listdir(LOGS)):
    d = os.path.join(LOGS, name)
    suite, site, file, line = open(os.path.join(d, 'meta.tsv')).read().rstrip('\n').split('\t')
    log = os.path.join(d, 'pg.csv')
    if not os.path.exists(log):
        print('\t'.join([suite, site, file, line, 'no-log', '0', '', name])); continue
    calls, open_calls, pre, history_outside = [], {}, [], 0
    for user, db, session, sql, detail in statements(log):
        if sql.startswith("SELECT 'HEL2301-BEFORE-MIGRATE'"):
            call = dict(user=user, db=db, versions=0); calls.append(call); open_calls[db] = call; continue
        if sql.startswith("SELECT 'HEL2301-AFTER-MIGRATE'"):
            open_calls.pop(db, None); continue
        if sql.startswith('INSERT INTO "public"."flyway_schema_history"'):
            if db in open_calls: open_calls[db]['versions'] += 1
            else: history_outside += 1
        word = re.match(r'[A-Za-z]*', sql).group(0).upper()
        if not calls:
            if word == 'SELECT':
                selects.add(re.sub(r"'[^']*'|\$\d+|\b\d+\b", '?', one(sql)))
            if word in NEUTRAL:
                if ';' in sql.rstrip().rstrip(';'):
                    pre.append((user, db, 'MULTI ' + one(sql)))
            elif not (user == 'postgres' and db == 'postgres' and HISTORY_DDL.match(sql)):
                pre.append((user, db, one(sql)))
    first = calls[0] if calls else None
    if first is None:
        verdict, why = 'never-migrates', (f'{pre[0][0]}@{pre[0][1]}: {pre[0][2]}' if pre else '')
    elif (first['user'], first['db']) != ('postgres', 'postgres'):
        verdict, why = 'other-role-or-db', f"first migrate as {first['user']}@{first['db']}" + (f'; before it: {pre[0][2]}' if pre else '')
    elif pre:
        verdict, why = 'changes-before-migration', f'{pre[0][0]}@{pre[0][1]}: {pre[0][2]}'
    elif first['versions'] != TOTAL:
        verdict, why = 'staged', f"first migrate call applied {first['versions']} of {TOTAL}"
    else:
        verdict, why = 'eligible', ''
    summary = ' '.join(f"{c['user']}@{c['db']}:{c['versions']}" for c in calls[:8])
    if history_outside: summary += f' history-inserts-outside-calls={history_outside}'
    print('\t'.join([suite, site, file, line, verdict, summary, why, name]))
with open(os.path.join(LOGS, '..', 'selects.txt'), 'a') as f:
    f.writelines(s + '\n' for s in sorted(selects))
