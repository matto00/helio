## MODIFIED Requirements

### Requirement: A single shared egress policy governs caller-influenced outbound fetches
The backend SHALL expose exactly one egress policy — the existing `ContentSourceSupport` denylist and its
validate-then-pin behavior — and every outbound HTTP fetch whose destination is influenced by caller-supplied input
SHALL be governed by it. A caller that cannot use the shared fetch helper (because it must issue a request the helper
does not build, such as one carrying a method, headers, body, or credential) SHALL still obtain its destination
decision and its pinned connection from the shared policy, and SHALL NOT reimplement any part of the address check.

The policy SHALL refuse: any scheme other than `http` or `https`; a URL with no host; a host that cannot be resolved;
and a host resolving to a loopback, link-local (including the `169.254.0.0/16` cloud-metadata range), RFC1918 private,
IPv6 site-local, IPv6 unique-local, any-local, or multicast address.

The policy SHALL also refuse a host resolving to any address in these special-use ranges, each as a whole prefix:

- IPv4: `0.0.0.0/8`, `100.64.0.0/10`, `192.0.0.0/24`, `198.18.0.0/15`, `240.0.0.0/4`
- IPv6 forms that embed an IPv4 address: `::/96`, `::ffff:0:0:0/96`, `64:ff9b::/96`, `64:ff9b:1::/48`, `2001::/32`,
  `2002::/16`

Refusal SHALL happen before any network connection to the destination is opened.

#### Scenario: A second address check is not introduced
- **WHEN** a caller-influenced outbound fetch site needs a destination decision
- **THEN** it obtains that decision from the shared policy
- **AND** no address-class, scheme, or host check is duplicated at the call site

#### Scenario: Every blocked address class is refused
- **WHEN** a caller-influenced outbound fetch targets a host resolving to a loopback, link-local, RFC1918 private,
  IPv6 site-local, IPv6 unique-local, any-local, or multicast address
- **THEN** the fetch is refused for each of those classes independently
- **AND** the error states that the host resolves to a disallowed address

#### Scenario: A special-use range is refused up to both of its edges
- **WHEN** a host resolves to the first or the last address of one of the listed special-use ranges
- **THEN** it is refused with the same error as any other disallowed address
- **AND** the nearest address outside the range is not refused on account of that range

#### Scenario: An IPv6 address that embeds a refused IPv4 address is refused
- **WHEN** a host resolves to `64:ff9b::a9fe:a9fe` or `2002:a9fe:a9fe::1`, which embed `169.254.169.254`
- **THEN** it is refused before any connection is opened, for an HTTP and for a JDBC destination

#### Scenario: A disallowed scheme is refused before any connection
- **WHEN** a caller-influenced outbound fetch targets a `file://`, `ftp://`, or `gopher://` URL
- **THEN** the fetch is refused and the error names the offending scheme
- **AND** no outbound connection is opened
