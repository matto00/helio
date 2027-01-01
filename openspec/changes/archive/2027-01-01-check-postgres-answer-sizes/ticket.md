# HEL-2346: PostgreSQL sources check the size of incoming data before reading it

## Description

Helio checks the sizes stated in a PostgreSQL source's answers before the driver reads them, so a read never uses more
memory than its limits allow.

**Done when**

- An answer whose parts do not add up, or that is larger than the read's limits, ends that read with an error Helio
  already has.
- This holds before and after login, and with and without TLS.
- Testing a connection uses a small, fixed limit of its own.
- The PostgreSQL driver is at 42.7.15.
- Ordinary PostgreSQL sources give the same rows, types and messages as before.

**Must not**

- Refuse a row or cell that the current limits accept.
- Weaken TLS checks or the rules on which hosts a source may reach.
- Change Helio's connection to its own database, apart from the driver version.
- Slow an ordinary read noticeably.
