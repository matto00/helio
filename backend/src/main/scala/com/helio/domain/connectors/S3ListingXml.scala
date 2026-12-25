package com.helio.domain.connectors

import java.io.ByteArrayInputStream
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamReader}
import scala.collection.mutable
import scala.util.control.NonFatal

/** HEL-583 D3: reads one `ListObjectsV2` reply (`ListBucketResult`). The endpoint is user-controlled, so: the JDK's own StAX reader with DTDs and
 *  external entities off (a reply with a DTD is refused), at most 1,000 entries, sizes, ETags and tokens parsed strictly, and "truncated" without a
 *  token refused. Text is coalesced, since an ETag arrives as `&quot;...&quot;`. The page body is capped by the fetch before it gets here. */
private[connectors] object S3ListingXml {

  private val MaxEtagChars = 256

  private def factory: XMLInputFactory = {
    val f = XMLInputFactory.newDefaultFactory()
    f.setProperty(XMLInputFactory.SUPPORT_DTD, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, java.lang.Boolean.FALSE)
    f.setProperty(XMLInputFactory.IS_COALESCING, java.lang.Boolean.TRUE)
    f
  }

  /** Thrown inside [[parse]] for anything that is not a listing; never leaves it. */
  private final class NotAListing extends RuntimeException(null, null, false, false)

  def parse(bytes: Array[Byte]): Either[ObjectFailure, ObjectPage] =
    try {
      val reader = factory.createXMLStreamReader(new ByteArrayInputStream(bytes))
      try Right(read(reader))
      finally reader.close()
    } catch {
      case NonFatal(_) => Left(ObjectFailure.BadListing)
    }

  private def refuse(): Nothing = throw new NotAListing

  private def read(r: XMLStreamReader): ObjectPage = {
    val refs      = mutable.ArrayBuffer.empty[ObjectRef]
    var truncated = Option.empty[Boolean]
    var token     = Option.empty[String]
    var depth     = 0
    var rootSeen  = false
    while (r.hasNext) r.next() match {
      case XMLStreamConstants.DTD => refuse()
      case XMLStreamConstants.START_ELEMENT =>
        depth += 1
        val name = r.getLocalName
        if (depth == 1) {
          if (name != "ListBucketResult") refuse()
          rootSeen = true
        } else if (depth == 2) name match {
          case "Contents" =>
            if (refs.size >= ObjectBucketSession.PageSize) refuse()
            refs += entry(r)
            depth -= 1
          case "IsTruncated" =>
            truncated = r.getElementText match {
              case "true"  => Some(true)
              case "false" => Some(false)
              case _       => refuse()
            }
            depth -= 1
          case "NextContinuationToken" =>
            val value = r.getElementText
            if (!ObjectBucketSession.validToken(value)) refuse()
            token = Some(value)
            depth -= 1
          case _ => ()
        }
      case XMLStreamConstants.END_ELEMENT => depth -= 1
      case _                              => ()
    }
    if (!rootSeen) refuse()
    truncated match {
      case Some(true)  => ObjectPage(refs.toVector, Some(token.getOrElse(refuse())))
      case Some(false) => ObjectPage(refs.toVector, None)
      case None        => refuse()
    }
  }

  /** One `Contents` element, consumed to its end tag: a `Key`, a `Size` and an `ETag`, each once, and at most one `LastModified`. */
  private def entry(r: XMLStreamReader): ObjectRef = {
    var key   = Option.empty[String]
    var size  = Option.empty[Long]
    var etag  = Option.empty[String]
    var time  = Option.empty[String]
    var depth = 1
    def once[A](current: Option[A], value: A): Option[A] = if (current.isEmpty) Some(value) else refuse()
    while (depth > 0) r.next() match {
      case XMLStreamConstants.START_ELEMENT =>
        depth += 1
        if (depth == 2) r.getLocalName match {
          case "Key" =>
            key = once(key, r.getElementText)
            depth -= 1
          case "Size" =>
            val text = r.getElementText
            if (!text.matches("[0-9]{1,18}")) refuse()
            size = once(size, text.toLong)
            depth -= 1
          case "ETag" =>
            val text = r.getElementText
            if (text.isEmpty || text.length > MaxEtagChars || !text.forall(c => c > ' ' && c < '\u007f')) refuse()
            etag = once(etag, text)
            depth -= 1
          case "LastModified" =>
            time = once(time, r.getElementText)
            depth -= 1
          case _ => ()
        }
      case XMLStreamConstants.END_ELEMENT => depth -= 1
      case _                              => ()
    }
    (key, size, etag) match {
      case (Some(k), Some(s), Some(e)) if k.nonEmpty => ObjectRef(k, s, e, s, time.flatMap(ObjectRef.writeTime))
      case _                                         => refuse()
    }
  }
}
