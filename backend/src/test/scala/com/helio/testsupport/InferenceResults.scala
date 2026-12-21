package com.helio.testsupport

import com.helio.domain.model.InferredSchema

import scala.language.implicitConversions

/** HEL-2205: schema inference and map classification return an `Either` (a batch can be refused for its nested names). A spec that feeds them plain data and
 *  checks the schema or the classification imports `InferenceResults._` to read the result directly; a refusal there fails the spec loudly. */
object InferenceResults {

  def unwrap[A](result: Either[String, A]): A = result.fold(message => throw new AssertionError(s"unexpected nested-name refusal: $message"), identity)

  implicit def schemaOf(result: Either[String, InferredSchema]): InferredSchema = unwrap(result)
  implicit def pathsOf(result: Either[String, Set[String]]): Set[String]        = unwrap(result)
}
