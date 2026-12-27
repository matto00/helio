package com.helio.domain.engine

import com.helio.domain.connectors.JsonValueScan
import com.helio.domain.model.StoredDelivery
import org.apache.pekko.util.ByteString

/** HEL-606 design D5: the ONE price of reading a stored delivery, used by the read's claim and by the stored `heap_bytes`, so the two
 *  cannot disagree. */
object StoredRowsPrice {

  /** What a payload with no stored price costs per byte in `incremental` mode (only an instance older than this code writes one): above the
   *  densest body's claim. */
  val UnpricedBytesPerByte: Long = 128L

  /** From an allocation-free scan of the stored text, before it is parsed: the parsed tree plus the rows kept from it (the scan counts no
   *  rows, so the value count stands in for them, which only over-states). It holds no term for repeated nested names, which cannot be
   *  counted without parsing: a delivery with no stored price in `replace` mode keeps exactly this claim. */
  def textClaim(text: String): Long = {
    val bytes = ByteString(text)
    val n     = JsonValueScan.scanWide(bytes, Long.MaxValue / 4)
    SourceReadLimits.estimateParseBytes(n.values, n.keys, bytes.length.toLong, n.width) +
      SourceReadLimits.restRowBytes(n.values, n.values, n.keys, bytes.length.toLong)
  }

  /** The stored price: [[textClaim]] plus two bytes for each repeated nested-name character past the free ones (`JsonFlattener`'s own count,
   *  bounded for one delivery but not over many). */
  def heapBytes(text: String, repeatedNameChars: Long): Long = textClaim(text) + 2L * repeatedNameChars

  /** What a read claims for one stored delivery. */
  def readClaim(delivery: StoredDelivery, incremental: Boolean): Long =
    delivery.heapBytes.getOrElse(
      if (incremental) delivery.byteCount * UnpricedBytesPerByte else textClaim(delivery.rows)
    )
}
