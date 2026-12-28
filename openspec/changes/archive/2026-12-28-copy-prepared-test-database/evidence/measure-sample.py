#!/usr/bin/env python3
"""usage: sample.py <worktree>/backend <out.tsv> <stop-file>. Every 0.5 s: java test JVMs (this run's and other worktrees') with
their start time, /tmp bytes used, and the size of any prepared cluster folder. Exits by itself once <stop-file> exists, or
after 15 minutes."""
import glob, os, sys, time

mine, out, stop = sys.argv[1], sys.argv[2], sys.argv[3]
hz = os.sysconf('SC_CLK_TCK')
btime = next(int(line.split()[1]) for line in open('/proc/stat') if line.startswith('btime'))


def size(folder):
    total = 0
    for root, _, files in os.walk(folder):
        for name in files:
            try:
                total += os.lstat(os.path.join(root, name)).st_size
            except OSError:
                pass
    return total


deadline = time.time() + 900
with open(out, 'w', buffering=1) as o:
    while not os.path.exists(stop) and time.time() < deadline:
        now = time.time()
        for pid in os.listdir('/proc'):
            if not pid.isdigit():
                continue
            try:
                if os.readlink(f'/proc/{pid}/exe').rsplit('/', 1)[-1] != 'java':
                    continue
                command = open(f'/proc/{pid}/cmdline', 'rb').read()
                # sbt 2 test forks are `...WorkerMain`; `sbt run` and older forks are `@/tmp/sbt-args...`.
                if not any(mark in command for mark in (b'sbt.internal.worker1.WorkerMain', b'sbt-args', b'ForkMain')):
                    continue
                cwd = os.readlink(f'/proc/{pid}/cwd')
                fields = open(f'/proc/{pid}/stat').read().rsplit(')', 1)[1].split()
            except OSError:
                continue
            start = btime + int(fields[19]) / hz
            cpu = (int(fields[11]) + int(fields[12])) / hz
            o.write(f"jvm\t{now:.3f}\t{pid}\t{start:.3f}\t{'mine' if cwd == mine else cwd}\t{cpu:.2f}\n")
        o.write(f'load\t{now:.3f}\t{os.getloadavg()[0]:.2f}\n')
        usage = os.statvfs('/tmp')
        o.write(f'tmp\t{now:.3f}\t{(usage.f_blocks - usage.f_bfree) * usage.f_frsize}\n')
        for folder in glob.glob('/tmp/epgprep*'):
            o.write(f'prepared\t{now:.3f}\t{folder}\t{size(folder)}\n')
        time.sleep(0.5)
