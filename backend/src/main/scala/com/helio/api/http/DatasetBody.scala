package com.helio.api.http

import org.apache.pekko.http.scaladsl.model.{HttpRequest, MediaTypes}
import org.apache.pekko.http.scaladsl.server.{MalformedRequestContentRejection, Rejection}
import org.apache.pekko.http.scaladsl.unmarshalling.{FromEntityUnmarshaller, FromRequestUnmarshaller, Unmarshaller}
import org.apache.pekko.util.ByteString
import spray.json._

/** HEL-2270: how a request body that carries dataset values is parsed (rows, row edit, schema change, dataset create and
 *  refresh, form submit). Spray takes a raw U+FFFF, which a browser sends as typed, as end of input, so the body fails with no
 *  row or column to name. Escaping it lets the dataset's own checks refuse the value.
 *
 *  ONLY for those routes: any other body's text goes to stores that cannot read the character back, so it keeps failing here. */
object DatasetBody {

  /** The escape makes the text longer, so a body holding more than this many is left alone, and fails as before. */
  val MaxRawCharacters: Int = 1000

  private val Raw: Char = 0xffff.toChar

  private val RawBytes: ByteString = ByteString(Raw.toString)

  /** The body as JSON. A body without the character is parsed exactly as any other request body is. */
  def parse(body: ByteString): JsValue =
    Some(body).filter(holdsRawCharacter).flatMap(b => escaped(b.utf8String)) match {
      case Some(readable) => JsonParser(ParserInput(readable))
      case None           => JsonParser(ParserInput(body.toArray)) // the same UTF-8 decode as spray's marshalling support
    }

  /** Whether a body holds the raw character: a route that takes several kinds asks this before accepting a non-dataset one. */
  def holdsRawCharacter(body: ByteString): Boolean = body.indexOfSlice(RawBytes) >= 0

  /** `text` with every raw U+FFFF written as its escape; `None` when there are too many. One after an odd run of
   *  backslashes is not JSON, so it stays raw and the parse fails. */
  private def escaped(text: String): Option[String] = {
    val count = text.count(_ == Raw)
    if (count > MaxRawCharacters) None
    else {
      val out          = new java.lang.StringBuilder(text.length + 5 * count)
      var backslashes  = 0
      text.foreach { c =>
        if (c == Raw && backslashes % 2 == 0) out.append("\\uffff") else out.append(c)
        backslashes = if (c == '\\') backslashes + 1 else 0
      }
      Some(out.toString)
    }
  }

  private val bytes: FromEntityUnmarshaller[ByteString] =
    Unmarshaller.byteStringUnmarshaller.forContentTypes(MediaTypes.`application/json`).map { data =>
      if (data.isEmpty) throw Unmarshaller.NoContentException // a CSV refresh sends no body
      data
    }

  private def request[T](entity: FromEntityUnmarshaller[T]): FromRequestUnmarshaller[T] =
    Unmarshaller.messageUnmarshallerFromEntityUnmarshaller(entity)

  /** A dataset route's request body. */
  def of[T](implicit reader: RootJsonReader[T]): FromRequestUnmarshaller[T] = request(bytes.map(data => reader.read(parse(data))))

  /** For a route that takes several kinds: the body, and whether it needed the escape, which only a dataset body may. */
  val jsonWithRawFlag: FromRequestUnmarshaller[(JsValue, Boolean)] = request(bytes.map(data => (parse(data), holdsRawCharacter(data))))

  /** The refusal of a body that is not JSON, as the route's own unmarshaller would give it. */
  val notJson: Rejection =
    MalformedRequestContentRejection(BodyDecodeErrors.NotJson, new JsonParser.ParsingException(BodyDecodeErrors.NotJson))
}
