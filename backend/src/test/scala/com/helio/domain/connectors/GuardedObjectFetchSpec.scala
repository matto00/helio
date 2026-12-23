package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.Failure
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import scala.concurrent.Await
import scala.concurrent.duration._
import scala.util.Success

/** HEL-564 D3: the guarded byte fetch. 2xx only, no redirect followed, non-2xx bodies discarded, a body over the cap fails while reading, and the
 *  SSRF guard refuses a loopback host unless a spec injects the test seams. */
class GuardedObjectFetchSpec extends AnyWordSpec with Matchers with GcsStub {

  private def fetcher(open: Boolean = true) =
    if (open) new GuardedObjectFetch((_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(gcsSystem)
    else new GuardedObjectFetch()(gcsSystem)

  private def get(f: GuardedObjectFetch, cap: Long = 100L) =
    Await.result(f.get(s"$stubOrigin/x", List(headers.Authorization(headers.OAuth2BearerToken("t"))), cap, 5.seconds), 10.seconds)

  "the guarded fetch" should {
    "return the bytes of a 2xx and send the headers it was given" in {
      reset(_ => mediaBytes("hello"))
      new String(get(fetcher()).toOption.get) shouldBe "hello"
      seenList.head.authorization shouldBe Some("Bearer t")
    }

    "fail a declared body over the cap and a streamed one" in {
      reset(_ => mediaBytes("x" * 500))
      get(fetcher()) shouldBe Left(Failure.TooLarge)
      reset(_ => HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/octet-stream`, Source(List.fill(10)(ByteString("y" * 50))))))
      get(fetcher()) shouldBe Left(Failure.TooLarge)
    }

    "report a non-2xx status without its body, and treat a 3xx as a failure" in {
      reset(_ => status(403))
      get(fetcher()) shouldBe Left(Failure.Status(403))
      reset(_ => HttpResponse(StatusCodes.Found, headers = List(headers.Location("http://127.0.0.1:1/"))))
      get(fetcher()) shouldBe Left(Failure.Status(302))
      seenList.size shouldBe 1
    }

    "refuse a loopback host through the egress guard, with no request" in {
      reset(_ => mediaBytes("hello"))
      get(fetcher(open = false)) shouldBe a[Left[_, _]]
      seenList shouldBe empty
    }
  }
}
