package com.helio.testsupport

import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.domain.model.{SqlSourceConfig, SqlTlsMode}
import spray.json.JsString

/** HEL-1864 D6 (a)(iii): the one helper by which an existing spec that reads a SQL source from the NON-TLS embedded Postgres says so. The default is now
 *  `verify`, which refuses a server with no TLS (that refusal is what the TLS specs prove); these specs test something else (rows, caps, guards, routes),
 *  and before HEL-1864 they connected without verification, which is exactly what `insecure` means. One overload per type. */
object SqlTestTls {

  def insecure(config: SqlSourceConfig): SqlSourceConfig = config.copy(tlsMode = SqlTlsMode.Insecure)

  def insecure(payload: SqlSourceConfigPayload): SqlSourceConfigPayload = payload.copy(tlsMode = Some(JsString(SqlTlsMode.Insecure.wire)))
}
