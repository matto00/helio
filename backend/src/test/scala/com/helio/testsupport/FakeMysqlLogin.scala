package com.helio.testsupport

import java.nio.charset.StandardCharsets.UTF_8
import java.security.{MessageDigest, SecureRandom}
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import javax.crypto.{Mac, SecretKeyFactory}
import javax.crypto.spec.{PBEKeySpec, SecretKeySpec}
import scala.jdk.CollectionConverters._

/** HEL-2256: the login methods a [[FakeMysqlServer]] can switch a client to, instead of accepting it at once. */
sealed trait FakeMysqlLogin {

  private val seen = new ConcurrentLinkedQueue[String]()

  /** What the client has sent so far in the switched login, in order (names only, never a value). */
  def received: List[String] = seen.asScala.toList

  protected def note(what: String): Unit = { seen.add(what); () }

  /** Runs the switched login over `read`/`write` (one packet each). True when the server should answer OK. */
  def exchange(read: () => Array[Byte], write: Array[Byte] => Unit): Boolean
}

object FakeMysqlLogin {

  private def authSwitch(plugin: String, data: Array[Byte]): Array[Byte] =
    Array(0xfe.toByte) ++ plugin.getBytes(UTF_8) ++ Array[Byte](0) ++ data

  /** `authentication_ldap_sasl_client` with a whole SCRAM-SHA-256 exchange. With `verify` the client's proof is checked and the login is
   *  answered; without it the server says nothing after the client's last message (so the test server spends no CPU on a large count). */
  final class LdapSasl(iterations: Int, password: String, verify: Boolean = true) extends FakeMysqlLogin {

    def exchange(read: () => Array[Byte], write: Array[Byte] => Unit): Boolean = {
      write(authSwitch("authentication_ldap_sasl_client", "SCRAM-SHA-256".getBytes(UTF_8)))
      val first = new String(read(), UTF_8)
      note("client-first")
      val bare  = first.substring(first.indexOf("n="))
      val nonce = bare.substring(bare.indexOf(",r=") + 3) + Base64.getEncoder.encodeToString(random(12))
      val salt  = random(16)
      val serverFirst = s"r=$nonce,s=${Base64.getEncoder.encodeToString(salt)},i=$iterations"
      write(Array[Byte](1) ++ serverFirst.getBytes(UTF_8))
      val last = new String(read(), UTF_8)
      note("client-final")
      if (!verify) { read(); false }
      else check(bare, serverFirst, last, salt, write)
    }

    private def check(bare: String, serverFirst: String, last: String, salt: Array[Byte], write: Array[Byte] => Unit): Boolean = {
      val at           = last.lastIndexOf(",p=")
      val withoutProof = last.substring(0, at)
      val proof        = Base64.getDecoder.decode(last.substring(at + 3))
      val auth         = s"$bare,$serverFirst,$withoutProof".getBytes(UTF_8)
      val factory      = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
      val salted       = factory.generateSecret(new PBEKeySpec(password.toCharArray, salt, iterations, 256)).getEncoded
      val stored       = sha(mac(salted, "Client Key".getBytes(UTF_8)))
      val clientKey    = proof.zip(mac(stored, auth)).map { case (a, b) => (a ^ b).toByte }
      val good         = MessageDigest.isEqual(sha(clientKey), stored)
      if (good) {
        note("proof-verified")
        val signature = mac(mac(salted, "Server Key".getBytes(UTF_8)), auth)
        write(Array[Byte](1) ++ s"v=${Base64.getEncoder.encodeToString(signature)}".getBytes(UTF_8))
      }
      good
    }
  }

  /** `mysql_native_password`, the client's scramble checked against `password`. */
  final class NativePassword(password: String) extends FakeMysqlLogin {
    def exchange(read: () => Array[Byte], write: Array[Byte] => Unit): Boolean = {
      val salt = printableSalt()
      write(authSwitch("mysql_native_password", salt :+ 0.toByte))
      val token    = read()
      val once     = hash("SHA-1", password.getBytes(UTF_8))
      val expected = xor(once, hash("SHA-1", salt ++ hash("SHA-1", once)))
      val good     = MessageDigest.isEqual(token, expected)
      if (good) note("password-verified")
      good
    }
  }

  /** `caching_sha2_password`: the scramble checked against `password` (fast path), or with `full` the password itself asked for, which
   *  a client sends only over TLS. */
  final class CachingSha2(password: String, full: Boolean = false) extends FakeMysqlLogin {
    def exchange(read: () => Array[Byte], write: Array[Byte] => Unit): Boolean = {
      val salt = printableSalt()
      write(authSwitch("caching_sha2_password", salt :+ 0.toByte))
      val token    = read()
      val once     = sha(password.getBytes(UTF_8))
      val scramble = MessageDigest.isEqual(token, xor(once, sha(sha(once) ++ salt)))
      val good =
        if (full) {
          write(Array[Byte](1, 4))
          MessageDigest.isEqual(read(), password.getBytes(UTF_8) :+ 0.toByte)
        } else {
          if (scramble) write(Array[Byte](1, 3))
          scramble
        }
      if (good) note("password-verified")
      good
    }
  }

  /** `authentication_kerberos_client` for `spn` in `realm`; the server sends the switch and then only listens. */
  final class Kerberos(spn: String, realm: String) extends FakeMysqlLogin {
    def exchange(read: () => Array[Byte], write: Array[Byte] => Unit): Boolean = {
      def field(s: String) = Array[Byte]((s.length & 0xff).toByte, (s.length >> 8).toByte) ++ s.getBytes(UTF_8)
      write(authSwitch("authentication_kerberos_client", field(spn) ++ field(realm)))
      read()
      note("token")
      read()
      false
    }
  }

  private def random(n: Int): Array[Byte] = { val b = new Array[Byte](n); new SecureRandom().nextBytes(b); b }

  private def mac(key: Array[Byte], message: Array[Byte]): Array[Byte] = {
    val m = Mac.getInstance("HmacSHA256")
    m.init(new SecretKeySpec(key, "HmacSHA256"))
    m.doFinal(message)
  }

  private def sha(bytes: Array[Byte]): Array[Byte] = hash("SHA-256", bytes)

  private def hash(algorithm: String, bytes: Array[Byte]): Array[Byte] = MessageDigest.getInstance(algorithm).digest(bytes)

  private def xor(a: Array[Byte], b: Array[Byte]): Array[Byte] = a.zip(b).map { case (x, y) => (x ^ y).toByte }

  /** 20 bytes with no zero among them, as a real server's salt. */
  private def printableSalt(): Array[Byte] = Base64.getEncoder.encode(random(15))
}
