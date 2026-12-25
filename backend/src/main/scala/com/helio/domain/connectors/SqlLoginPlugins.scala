package com.helio.domain.connectors

import com.mysql.cj.protocol.a.NativePacketPayload
import com.mysql.cj.protocol.a.authentication.{AuthenticationKerberosClient, AuthenticationLdapSaslClientPlugin}

import java.nio.charset.StandardCharsets.UTF_8
import java.util.{Arrays, List => JList}
import scala.util.Try

/** HEL-2256: an LDAP SASL server asked for more iterations than [[SqlLoginStep.MaxIterations]]; an ordinary failed connection. */
final class SqlLoginIterationsException extends RuntimeException("SQL login refused: the server asked for too many iterations")

/** HEL-2256: Connector/J's two login methods whose work does not wait on the connection's socket (LDAP SASL computes a password key,
 *  Kerberos talks to its key server). The two plugins below run the driver's own step, unchanged, on a helper pool and wait for what
 *  is left of the connection deadline. A step left behind ends by itself; its result or exception is dropped. Nothing here logs. */
private[connectors] object SqlLoginStep {

  /** RFC 7677 asks for at least 4,096 and pgjdbc's own cap is 100,000; this bounds how long a step left behind can run. */
  val MaxIterations = 10000000

  def apply(pool: SqlHelperPools => SqlHelperPool)(step: => Boolean): Boolean = {
    // A query's cancel connection logs in on a thread with no deadline; its step waits at most the default limit.
    val deadline = SqlConnectDeadline.current.getOrElse(SqlConnectDeadline(SqlConnectDeadline.DefaultLimit))
    pool(deadline.pools).within(deadline.leftNanos)(step).getOrElse(throw deadline.exceeded)
  }

  /** Whether the server's message asks for more than [[MaxIterations]]. Read without moving the packet's position, split and parsed
   *  as the driver does it; anything that does not parse is left to the driver. */
  def tooManyIterations(message: NativePacketPayload): Boolean = {
    val text = new String(Arrays.copyOfRange(message.getByteBuffer, message.getPosition, message.getPayloadLength), UTF_8)
    text.split(",").exists { attribute =>
      attribute.split("=", 2) match {
        case Array("i", count) => Try(Integer.parseInt(count)).toOption.exists(_ > MaxIterations)
        case _                 => false
      }
    }
  }
}

/** Named in the driver property `authenticationPlugins`: it replaces the built-in of the same protocol name. */
final class SqlLdapSaslPlugin extends AuthenticationLdapSaslClientPlugin {
  override def nextAuthenticationStep(fromServer: NativePacketPayload, toServer: JList[NativePacketPayload]): Boolean = {
    if (SqlLoginStep.tooManyIterations(fromServer)) throw new SqlLoginIterationsException
    SqlLoginStep(_.ldap)(super.nextAuthenticationStep(fromServer, toServer))
  }
}

/** Named in the driver property `authenticationPlugins`: it replaces the built-in of the same protocol name. */
final class SqlKerberosPlugin extends AuthenticationKerberosClient {
  override def nextAuthenticationStep(fromServer: NativePacketPayload, toServer: JList[NativePacketPayload]): Boolean =
    SqlLoginStep(_.kerberos)(super.nextAuthenticationStep(fromServer, toServer))
}
