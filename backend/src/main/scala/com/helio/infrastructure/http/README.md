# HTTP

`OutboundClientSettings`: the connection settings every outbound Pekko HTTP connection is built from. With
them, outbound reply headers are never quoted in the log.

Does NOT hold: the clients themselves (`ai/`, `email/`, `services/`) or the server's request parsing
(`application.conf`).
