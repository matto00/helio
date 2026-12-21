package com.helio.domain.steps

/** What [[CsvFieldScan.scan]] found. `rows` holds the header and then the data rows up to, not including, the first row whose field count
 *  differs from the header's; nothing is stored after that row. The counts cover EVERY data row and field, stored or not. */
private[steps] final case class CsvScan(
    rows: Vector[Vector[String]],
    dataRowCount: Long,
    dataFieldChars: Long,
    firstUnevenWidth: Option[Int],
    unterminatedQuote: Boolean
)

/** The csv -> json step's CSV reader (RFC 4180-ish): quoted fields (embedded commas, quotes and newlines, `""` for a quote), `\r\n` or `\n`
 *  row separators. A quote opens a quoted field only at the START of a field (nothing in it so far); once closed, no further unescaped quote
 *  is expected before the next separator.
 *
 *  HEL-2203: a row's fields are stored only up to the header's width, and once a row is uneven nothing more is stored, because that row is
 *  the one the step reports. Fields past the width, and everything after the first uneven row, are still read and counted: an unterminated
 *  quote later in the text must still win over the uneven-row error, and the size check the draft preview runs needs the totals. A field
 *  that is not stored is tracked by its length, so "the field is empty so far" means what it did when every field was stored. */
private[steps] object CsvFieldScan {

  def scan(text: String): CsvScan = {
    if (text.isEmpty) return CsvScan(Vector.empty, 0L, 0L, None, unterminatedQuote = false)
    val rows        = Vector.newBuilder[Vector[String]]
    var fields      = Vector.newBuilder[String]
    val field       = new StringBuilder
    var fieldLen    = 0
    var fieldCount  = 0
    var width       = -1 // the header's field count, known once its row ends
    var stopped     = false
    var storing     = true
    var inQuotes    = false
    var rowHasContent = false
    var dataRows    = 0L
    var dataChars   = 0L
    var uneven      = Option.empty[Int]
    var i           = 0
    val n           = text.length

    def append(c: Char): Unit = { fieldLen += 1; if (storing) field.append(c) }
    def endField(): Unit = {
      if (storing) fields += field.toString()
      if (width >= 0) dataChars += fieldLen
      field.clear()
      fieldLen = 0
      fieldCount += 1
      storing = !stopped && (width < 0 || fieldCount < width)
    }
    def endRow(): Unit = {
      endField()
      if (width < 0) { rows += fields.result(); width = fieldCount }
      else {
        dataRows += 1
        if (!stopped) {
          if (fieldCount == width) rows += fields.result()
          else { stopped = true; uneven = Some(fieldCount) }
        }
      }
      if (!stopped) fields = Vector.newBuilder[String]
      fieldCount = 0
      rowHasContent = false
      storing = !stopped
    }

    while (i < n) {
      val c = text.charAt(i)
      if (inQuotes) {
        rowHasContent = true
        if (c == '"') {
          if (i + 1 < n && text.charAt(i + 1) == '"') { append('"'); i += 2 }
          else { inQuotes = false; i += 1 }
        } else { append(c); i += 1 }
      } else {
        c match {
          case '"' if fieldLen == 0 => inQuotes = true; rowHasContent = true; i += 1
          case ','                  => rowHasContent = true; endField(); i += 1
          case '\r' =>
            rowHasContent = true
            if (i + 1 < n && text.charAt(i + 1) == '\n') { endRow(); i += 2 } else { endRow(); i += 1 }
          case '\n' => rowHasContent = true; endRow(); i += 1
          case _    => rowHasContent = true; append(c); i += 1
        }
      }
    }
    if (inQuotes) return CsvScan(Vector.empty, 0L, 0L, None, unterminatedQuote = true)
    if (rowHasContent) endRow()
    CsvScan(rows.result(), dataRows, dataChars, uneven, unterminatedQuote = false)
  }
}
