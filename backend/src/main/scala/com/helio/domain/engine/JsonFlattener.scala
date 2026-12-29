package com.helio.domain.engine

import spray.json._

import java.util.{Arrays => JArrays, HashMap => JHashMap, HashSet => JHashSet, LinkedHashMap => JLinkedHashMap}
import scala.collection.{immutable, mutable}
import scala.jdk.CollectionConverters._

/** HEL-599 design.md D1 — the single traversal both schema inference and row materialisation
 *  must derive from. Before this existed, `SchemaInferenceEngine.flattenObject` recursed into
 *  nested `JsObject`s while `PipelineRowJson.jsRowToRow` mapped only one level, so an inferred
 *  schema could advertise a dotted column (`stats.pts_ppr`) that the materialised row never carried.
 *  Duplicating the traversal a second time (rather than extracting it) would only restore
 *  agreement today and let it drift again tomorrow -- so both call sites project the same
 *  `leaves` enumeration through their own, unrelated value-conversion logic
 *  (`SchemaInferenceEngine.inferJsonType` / `PipelineRowJson.jsValueToAny`). `JsonFlattener`
 *  itself knows nothing about types or engine row values -- structure only.
 *
 *  Contract:
 *   - Object values recurse; every other `JsValue` (including `JsArray`) is a leaf at its own
 *     dotted path (design D2 legacy numbering / HEL-599). Array-of-scalars and array-of-objects
 *     are treated identically -- index expansion is rejected because a row's array length would
 *     make the column set depend on that row's data, reproducing the same ordering-dependent-
 *     schema failure HEL-858 exists to fix on the merge side.
 *   - Traversal is bounded by `MaxDepth`. An object encountered AT the bound is treated as a
 *     leaf (its compact JSON text, same as an array) rather than raising or silently dropping
 *     the column -- degrade, don't fail (design D3, HEL-599 numbering).
 *   - The returned `Seq` contains AT MOST ONE pair per dotted path -- deduplicated inside `leaves`
 *     itself, not left for each caller to fold into a `Map` on its own. A duplicate-path collision
 *     (`{"a.b": 1, "a": {"b": 2}}`) resolves deterministically to "last-in-original-walk-order
 *     wins" (design D4, HEL-599 numbering). Deduplicating here (rather than trusting every
 *     projection to fold pairs into a `Map`) is what makes "exactly one `a.b` column" true on
 *     BOTH projections, including `SchemaInferenceEngine.flattenObject`'s `InferredField`
 *     sequence -- which, unlike a row, is never folded into a `Map` by its own consumer.
 *     Final-gate skeptic round 1 found exactly this: a caller-side-only fold left a
 *     duplicate-named field in the schema while the row deduplicated, silently breaking the
 *     "schema and rows never disagree" guarantee on its own collision edge case. The returned
 *     `Seq` is additionally sorted by path for a stable, readable order (a global path sort, not
 *     the previous per-level `sortBy` `SchemaInferenceEngine.flattenObject` used before this
 *     ticket).
 *   - Purely per-object: no cross-row merge policy lives here. HEL-858 replaced the old
 *     `SchemaInferenceEngine.mergeObjects` (which merged raw objects at the top level, before
 *     flattening, first-non-null-wins) with `SchemaInferenceEngine.inferFromObjects`, a
 *     union/widen over the leaf *paths* this traversal produces -- without needing any change to
 *     this traversal itself, exactly as anticipated below.
 *
 *  HEL-1015 design.md D1/D2/D4: a path whose keys are DATA, not schema (a map), must not explode
 *  into one column per key. `detectMapPaths` computes that classification ONCE, cross-row, over a
 *  batch; `leaves`/`flattenJsObject` then take the resulting `mapPaths` set as a REQUIRED
 *  parameter (no default, no same-named single-arg overload) so a missed consumer is a
 *  compile-time error rather than a silent schema/row divergence -- the worst-case failure this
 *  design exists to rule out. Test-only / genuinely-single-object callers use the separately
 *  NAMED `leavesUnclassified` / `flattenJsObjectUnclassified` helpers below so an intentionally
 *  unclassified call is explicit and greppable, never an accidental omission.
 */
object JsonFlattener {

  /** Depth beyond which a nested object is treated as a leaf rather than recursed into.
   *  Far beyond any real API shape (the Sleeper payload driving this ticket nests 3 deep) while
   *  still finite, so a pathological or cyclic-looking response cannot grow the column set
   *  without bound. */
  val MaxDepth: Int = 10

  /** HEL-1015 design D2: coverage threshold below which a path is a map candidate. */
  private val MapCoverageThreshold: Double = 0.25

  /** HEL-1015 design D3: fewer than this many object-rows at a path gives no cross-row signal,
   *  so classification defaults to STRUCT (today's behaviour, the conservative direction). */
  private val MinObjectRowsForMapClassification: Int = 2

  /** HEL-1015 design D2/D2a: classify every nested-object path across `objects` as MAP or
   *  STRUCT, cross-row, in one batch pass, and return the set of dotted paths classified MAP.
   *
   *  Compound rule (D2): a path P, present as a `JsObject` in a set of rows R, is a MAP iff
   *  `|R| >= 2` AND `coverage < 0.25` AND `intersection` (keys present in EVERY row of R) is
   *  empty. `coverage = mean(|keys(row)| / |union(keys)|)` over R. Both conjuncts are load-
   *  bearing: coverage alone misclassifies a variant/polymorphic payload (a `type` discriminator
   *  plus variant-specific fields) as MAP; the intersection conjunct rejects that case because
   *  every variant shares its discriminator while a genuine map's data-dependent keys have no
   *  reason to recur in every row.
   *
   *  Recursion (D2a): OUTERMOST-WINS -- once a path is classified MAP, nothing beneath it is
   *  classified (it becomes one leaf under D4). Denominator for a nested path's coverage is the
   *  number of rows in which its PARENT is present as an object, not the total batch size, so an
   *  optional nested struct is not penalised for its parent's absence. A path at `MaxDepth` is
   *  never classified -- `leaves`/`walk` already treat it as a leaf regardless.
   *
   *  HEL-2205: this is also the only gate on the text of nested names (a nested name repeats its parents' names). A `Left` carries
   *  [[SourceReadLimits.NestedNamesTooLongMessage]] when, over the whole batch, the repeated text of the names classified, the repeated
   *  text of the names `leaves` will visit, or the distinct names (counted as JSON, see [[SourceReadLimits.jsonCountedLength]]) pass
   *  their limits. It builds no name past a limit; a top-level name is the key itself and costs nothing.
   *
   *  HEL-2212: it is the only gate on column names that share a hash code, too. Rows are hashed maps keyed by the full dotted name of a column, so more than
   *  [[SourceReadLimits.MaxSameHashNames]] different columns with one `String.hashCode` would make every later build of a row quadratic; such a batch is a
   *  `Left` carrying [[SourceReadLimits.FlattenSameHashMessage]], which quotes no name. The names counted are those of the columns the batch yields: a name
   *  with a leaf at it in some row (a value that is not an object, a path classified MAP, or an object at the depth bound), once per route to it. A name that is
   *  only a parent is not a column; what is under a MAP path or in an array is never a name. The count keeps one `Int` per name (the hash code of the full name,
   *  worked out from the parent's hash code and the characters of the key, so no name is built), sorts them at the end and looks for nine alike: no outside name
   *  goes into a hashed collection of ours (the collections here are `java.util` ones, which tree a crowded bucket), and the sort has no input a sender can pick.
   *  Classifying reads each field of each row once per level (a level's rows are grouped by name in one pass), not once per row and distinct name. */
  def detectMapPaths(objects: Seq[JsObject]): Either[String, Set[String]] = detectColumns(objects).map(_.mapPaths)

  /** The map paths of a batch and what its columns will cost (HEL-2215 D1/D2), counted by the same pass: the number of different column names (where the
   *  flattener records a column, not a parent-only name) and their JSON-counted characters, top-level names included. A batch over
   *  [[SchemaReadLimits.MaxReplyColumns]] columns is a `Left` carrying [[SchemaReadLimits.TooManyColumnsMessage]] before anything is built. */
  final case class ColumnCounts(
      mapPaths: Set[String],
      columns: Int,
      columnNameChars: Long,
      /** HEL-606: the object paths read as separate columns; empty unless `known` paths were given. Sorted, never hashed: these are a
       *  sender's names, and unlike map paths they are not columns, so the same-hash limit does not bound them (HEL-2212). */
      structPaths: immutable.TreeSet[String] = immutable.TreeSet.empty[String],
      /** The repeated text of the names `leaves` visits, past [[SourceReadLimits.NestedNameFreeChars]] of each, over every row. */
      repeatedNameChars: Long = 0L
  )

  /** HEL-606 design D4: object paths whose shape is already decided. A path in either set keeps it, whatever this batch looks like. */
  final case class KnownPaths(struct: Set[String], map: Set[String])

  def detectColumns(objects: Seq[JsObject], known: Option[KnownPaths] = None): Either[String, ColumnCounts] = {
    val mapPaths    = new JHashSet[String]
    val structPaths = new JHashSet[String]
    val counts      = new NameCounts
    val hashes      = new ColumnHashes

    def isMapPath(path: String, rows: collection.Seq[JsObject]): Boolean = known match {
      case Some(k) if k.map.contains(path)    => true
      case Some(k) if k.struct.contains(path) => false
      case _                                  => rows.size >= MinObjectRowsForMapClassification && looksLikeMap(rows)
    }

    def classify(rowsAtLevel: collection.Seq[JsObject], prefix: String, prefixCounted: Long, prefixHash: Int, depth: Int): Unit = {
      if (rowsAtLevel.isEmpty || depth >= MaxDepth) return
      // One pass over the level: per name, whether some row holds a non-object there, and the rows that hold an object (in row order: the coverage is a float sum).
      val entries = new JLinkedHashMap[String, LevelEntry]
      rowsAtLevel.foreach(_.fields.foreach { case (key, value) =>
        var entry = entries.get(key)
        if (entry == null) { entry = new LevelEntry; entries.put(key, entry) }
        value match {
          case o: JsObject => entry.objects += o
          case _           => entry.hasNonObject = true
        }
      })
      val it = entries.entrySet().iterator()
      while (it.hasNext) {
        val en         = it.next()
        val key        = en.getKey
        val entry      = en.getValue
        val keyCounted = SourceReadLimits.jsonCountedLength(key)
        // A top-level name is the key itself: nothing is built, so nothing is charged.
        val nameCounted = if (prefix.isEmpty) 0L else prefixCounted + 1L + keyCounted
        counts.addDistinct(nameCounted)
        val nameHash    = hashOfName(prefix.isEmpty, prefixHash, key)
        val columnChars = if (prefix.isEmpty) keyCounted else nameCounted
        val presentRows = if (depth >= MaxDepth - 1) mutable.ArrayBuffer.empty[JsObject] else entry.objects
        if (presentRows.nonEmpty) {
          counts.addRepeatedWhileClassifying(nameCounted)
          val fullPath = if (prefix.isEmpty) key else s"$prefix.$key"
          if (isMapPath(fullPath, presentRows)) {
            mapPaths.add(fullPath)
            hashes.add(nameHash, columnChars)
            // Outermost-wins (D2a): a path classified MAP is one leaf under D4 -- nothing
            // beneath it is classified or emitted.
          } else {
            if (known.isDefined) structPaths.add(fullPath)
            if (entry.hasNonObject) hashes.add(nameHash, columnChars)
            classify(presentRows, fullPath, if (prefix.isEmpty) keyCounted else nameCounted, nameHash, depth + 1)
          }
        } else hashes.add(nameHash, columnChars) // a leaf in every row: a non-object, or an object at the depth bound
      }
    }

    // The walk pass charges every name `leaves` will visit, over every row, before any caller flattens a row.
    def charge(obj: JsObject, prefix: String, prefixCounted: Long, depth: Int, maps: Set[String]): Unit =
      obj.fields.foreach { case (key, value) =>
        val keyCounted  = SourceReadLimits.jsonCountedLength(key)
        val nameCounted = if (prefix.isEmpty) 0L else prefixCounted + 1L + keyCounted
        counts.addRepeatedWhileWalking(nameCounted)
        value match {
          case nested: JsObject if depth < MaxDepth - 1 =>
            val fullKey = if (prefix.isEmpty) key else s"$prefix.$key"
            if (!maps.contains(fullKey)) charge(nested, fullKey, if (prefix.isEmpty) keyCounted else nameCounted, depth + 1, maps)
          case _ => ()
        }
      }

    try {
      classify(objects, prefix = "", prefixCounted = 0L, prefixHash = 0, depth = 0)
      if (hashes.anyOverLimit) Left(SourceReadLimits.FlattenSameHashMessage)
      else {
        val maps = mapPaths.asScala.toSet
        objects.foreach(charge(_, prefix = "", prefixCounted = 0L, depth = 0, maps))
        // A path that is a map by one route (a literal dotted key) is a map by every route.
        structPaths.removeAll(mapPaths)
        Right(ColumnCounts(maps, hashes.size, hashes.chars, immutable.TreeSet.from(structPaths.asScala), counts.walked))
      }
    } catch {
      case _: ColumnLimitExceeded => Left(SchemaReadLimits.TooManyColumnsMessage)
      case _: NameLimitExceeded   => Left(SourceReadLimits.NestedNamesTooLongMessage)
    }
  }

  /** What one level of rows holds under one name: the rows whose value there is an object, and whether any row's value is not. */
  private final class LevelEntry {
    val objects      = mutable.ArrayBuffer.empty[JsObject]
    var hasNonObject = false
  }

  /** HEL-1015 D2: the compound map rule over the rows holding an object at one path (two or more of them). The names (a sender's) are counted in a `java.util` map,
   *  never hashed by a Scala collection. */
  private def looksLikeMap(rows: collection.Seq[JsObject]): Boolean = {
    val seenIn = new JHashMap[String, Array[Int]]
    rows.foreach(_.fields.foreach { case (name, _) =>
      val c = seenIn.get(name)
      if (c == null) seenIn.put(name, Array(1)) else c(0) += 1
    })
    val union    = seenIn.size
    val coverage = if (union == 0) 1.0 else rows.map(r => r.fields.size.toDouble / union).sum / rows.size
    // The intersection (names in EVERY row) is empty when no name has been seen in all of them.
    var inEveryRow = false
    val seen       = seenIn.values().iterator()
    while (seen.hasNext && !inEveryRow) inEveryRow = seen.next()(0) == rows.size
    coverage < MapCoverageThreshold && !inEveryRow
  }

  /** The `String.hashCode` of the full dotted name of `key` under a parent, from the parent's hash code: `h * 31 + c` over a dot and the key's characters. A parent
   *  whose NAME is empty (a top-level key of "") gives no leading dot, as in the path `walk` builds; its hash code is 0, but so can a non-empty name's be. */
  private[engine] def hashOfName(parentEmpty: Boolean, parentHash: Int, key: String): Int = {
    var h = if (parentEmpty) 0 else parentHash * 31 + '.'
    var i = 0
    while (i < key.length) { h = 31 * h + key.charAt(i); i += 1 }
    h
  }

  /** One hash code per column name counted, in a growable array; `anyOverLimit` sorts them and looks for [[SourceReadLimits.MaxSameHashNames]] + 1 alike. */
  private final class ColumnHashes {
    private var codes = new Array[Int](64)
    private var n     = 0
    private var columnChars = 0L
    def size: Int  = n
    def chars: Long = columnChars
    /** Records one column; the 750,001st throws before its name hash is stored. */
    def add(h: Int, counted: Long): Unit = {
      if (n >= SchemaReadLimits.MaxReplyColumns) throw new ColumnLimitExceeded
      if (n == codes.length) codes = JArrays.copyOf(codes, n * 2)
      codes(n) = h
      n += 1
      columnChars += counted
    }
    def anyOverLimit: Boolean = {
      JArrays.sort(codes, 0, n)
      val run = SourceReadLimits.MaxSameHashNames
      var i   = run
      while (i < n) { if (codes(i) == codes(i - run)) return true; i += 1 }
      false
    }
  }

  /** Thrown inside [[detectMapPaths]] the moment a count passes its limit, so no more text is built; carries no stack trace and never leaves this object. */
  private final class NameLimitExceeded extends RuntimeException(null, null, false, false)

  /** Thrown inside [[detectColumns]] when a batch would record more than [[SchemaReadLimits.MaxReplyColumns]] columns. */
  private final class ColumnLimitExceeded extends RuntimeException(null, null, false, false)

  /** The three counts of one batch (HEL-2205 D1/D2): repeated text while classifying, repeated text while walking, and the distinct names; each is checked
   *  as it grows. The two repeated counts only count what passes [[SourceReadLimits.NestedNameFreeChars]] of a name. */
  private final class NameCounts {
    private var repeatedClassifying = 0L
    private var repeatedWalking     = 0L
    private var distinct            = 0L

    def walked: Long = repeatedWalking

    def addDistinct(counted: Long): Unit = {
      distinct += counted
      if (distinct > SourceReadLimits.MaxDistinctNestedNameChars) throw new NameLimitExceeded
    }
    def addRepeatedWhileClassifying(counted: Long): Unit = {
      repeatedClassifying += excess(counted)
      if (repeatedClassifying > SourceReadLimits.MaxNestedNameExcessChars) throw new NameLimitExceeded
    }
    def addRepeatedWhileWalking(counted: Long): Unit = {
      repeatedWalking += excess(counted)
      if (repeatedWalking > SourceReadLimits.MaxNestedNameExcessChars) throw new NameLimitExceeded
    }
    private def excess(counted: Long): Long = math.max(0L, counted - SourceReadLimits.NestedNameFreeChars)
  }

  /** Enumerate `obj`'s leaves as `(dotted path, leaf JsValue)` pairs -- at most one pair per
   *  path, sorted by path. `mapPaths` (from `detectMapPaths`, computed once per batch by the
   *  caller) is REQUIRED: a path in `mapPaths` is a leaf carrying the object itself, exactly as
   *  `JsArray` is treated (HEL-1015 design D4), and is never recursed into. There is deliberately
   *  no same-named single-argument overload -- see `leavesUnclassified` for the explicit,
   *  separately-named test-only escape hatch (HEL-1015 design D1, final-gate CR2). */
  def leaves(obj: JsObject, mapPaths: Set[String]): Seq[(String, JsValue)] = {
    // `walk` can emit the same dotted path more than once on pathological input (a literal
    // dotted key colliding with a path generated by nesting). Fold to a `Map` first (last
    // pair in `walk`'s own emission order wins, deterministically -- design D4) so every
    // consumer -- including `SchemaInferenceEngine.flattenObject`, which builds an
    // `InferredField` `Seq` directly from this and never folds it into a `Map` itself -- sees
    // exactly one entry per path. Then re-sort for a stable, readable order.
    val deduped = walk(obj, prefix = "", depth = 0, mapPaths).foldLeft(immutable.HashMap.empty[String, JsValue]) {
      case (acc, (path, value)) => acc.updated(path, value)
    }
    deduped.toSeq.sortBy(_._1)
  }

  /** Test-only / genuinely-single-object escape hatch: classification is cross-row by
   *  construction (HEL-1015 Context 1) and impossible to compute from one object, so this is
   *  `leaves` with an empty `mapPaths` -- never flattens a map path -- named explicitly so an
   *  intentionally-unclassified call is greppable and never mistaken for an omitted parameter. */
  def leavesUnclassified(obj: JsObject): Seq[(String, JsValue)] = leaves(obj, Set.empty)

  /** Leaves re-assembled into a flat `JsObject` -- the shape the previews need (through `ObjectRowUnion.flatten`)
   *  so preview, the advertised schema, and the executed rows all agree (design D6). `mapPaths`
   *  is REQUIRED for the same reason as `leaves` (HEL-1015 design D1, final-gate CR1): preview is
   *  the third `JsonFlattener` consumer, and a single-argument version here would let it compile
   *  while silently flattening maps -- the exact divergence this design exists to make
   *  impossible. */
  def flattenJsObject(obj: JsObject, mapPaths: Set[String]): JsObject =
    JsObject(leaves(obj, mapPaths).toMap)

  /** Test-only / genuinely-single-object escape hatch, mirroring `leavesUnclassified`. */
  def flattenJsObjectUnclassified(obj: JsObject): JsObject = flattenJsObject(obj, Set.empty)

  private def walk(obj: JsObject, prefix: String, depth: Int, mapPaths: Set[String]): Seq[(String, JsValue)] =
    obj.fields.toSeq.flatMap { case (key, value) =>
      val fullKey = if (prefix.isEmpty) key else s"$prefix.$key"
      value match {
        case nested: JsObject if depth < MaxDepth - 1 && !mapPaths.contains(fullKey) =>
          walk(nested, fullKey, depth + 1, mapPaths)
        case _ =>
          // Non-object, OR an object encountered at the depth bound, OR a path classified MAP
          // (HEL-1015 D4): all three are leaves.
          Seq(fullKey -> value)
      }
    }
}
