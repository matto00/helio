package com.helio.domain.connectors

import java.security.spec.ECGenParameterSpec
import java.security.{KeyPair, KeyPairGenerator, MessageDigest, PublicKey}
import java.util.Base64

/** HEL-542: key pairs generated when the spec runs. Nothing here is committed key material. */
object SnowflakeTestKeys {

  lazy val pair: KeyPair     = rsa(2048)
  lazy val otherPair: KeyPair = rsa(2048)

  def rsa(bits: Int): KeyPair = {
    val g = KeyPairGenerator.getInstance("RSA")
    g.initialize(bits)
    g.generateKeyPair()
  }

  def ec(): KeyPair = {
    val g = KeyPairGenerator.getInstance("EC")
    g.initialize(new ECGenParameterSpec("secp256r1"))
    g.generateKeyPair()
  }

  def pem(label: String, der: Array[Byte]): String =
    s"-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, "\n".getBytes).encodeToString(der) + s"\n-----END $label-----\n"

  def pkcs8Pem(p: KeyPair): String = pem("PRIVATE KEY", p.getPrivate.getEncoded)

  lazy val privatePem: String = pkcs8Pem(pair)

  /** The base64 body of the private key, the part a leak would show. */
  lazy val privateBody: Vector[String] = privatePem.split("\n").toVector.filterNot(_.startsWith("-----")).filter(_.length >= 32)

  /** Snowflake's `RSA_PUBLIC_KEY_FP` form, computed here independently of the code under test. */
  def fingerprint(key: PublicKey): String =
    "SHA256:" + Base64.getEncoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(key.getEncoded))
}
