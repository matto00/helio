package com.helio.domain.engine

/** HEL-2215 D2/D3: what schema inference tells the rows pool about a reply. The engine counts the reply's columns and name characters, then runs the
 *  column-list build INSIDE [[around]]; an implementation charges before it runs and returns a `Left` (busy, too wide) without running it. The
 *  engine sits below the connector layer, so the pool-backed implementation lives with the unit (`SchemaUnit.charge`). */
trait SchemaCharge {
  def around[A](columns: Int, columnNameChars: Long)(build: => A): Either[String, A]
}

object SchemaCharge {

  /** No charge: the build runs as it always did (preview, SQL, a caller outside any request). */
  val None: SchemaCharge = new SchemaCharge {
    def around[A](columns: Int, columnNameChars: Long)(build: => A): Either[String, A] = Right(build)
  }
}
