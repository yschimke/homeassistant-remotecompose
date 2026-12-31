package ee.schimke.ha.designserver

import ee.schimke.composeai.rcplayer.edit.inlineEmbeddedDocuments
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcCoreText
import ee.schimke.composeai.rcplayer.protocol.RcDimensionType
import ee.schimke.composeai.rcplayer.protocol.RcDocLayout
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatConstant
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcHeaderProperty
import ee.schimke.composeai.rcplayer.protocol.RcHeaderValue
import ee.schimke.composeai.rcplayer.protocol.RcIntegerConstant
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcLongConstant
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcOperation
import ee.schimke.composeai.rcplayer.protocol.RcRootContentBehavior
import ee.schimke.composeai.rcplayer.protocol.RcRootLayout
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcTextLayout
import ee.schimke.composeai.rcplayer.protocol.RcWidthModifier

/**
 * Finished documents put into a container's: each takes the place of the text that marks its room
 * (`PlacedDesignCardConverter.marker`), as wide as that room and as tall as it draws there.
 *
 * rc-players' [inlineEmbeddedDocuments] does the merging. It drops the names of a child's values,
 * so they are given back here, as the container's bindings have them.
 */
object PlacedDesigns {
  /**
   * One document to put in: [design] where [marker] is drawn, its named values (with their `USER:`
   * prefix) and the texts and picture addresses in it renamed by [rename] and [text].
   */
  class Placed(
    val marker: String,
    val design: RcDocument,
    val rename: (String) -> String,
    val text: (String) -> String,
  )

  /** [container] with each of [placed] in its place, or null when one can't be. */
  fun place(container: RcDocument, placed: List<Placed>): RcDocument? =
    placed.fold(container as RcDocument?) { document, one -> document?.let { place(it, one) } }

  private fun place(container: RcDocument, placed: Placed): RcDocument? {
    // Lengths in the two documents have to mean the same.
    if (container.header.densityBehavior != placed.design.header.densityBehavior) return null
    val operations = container.operations
    val marker =
      operations.filterIsInstance<RcTextData>().singleOrNull { it.text == placed.marker }
        ?: return null
    val start = operations.indexOfFirst {
      (it is RcCoreText && it.textId == marker.id) || (it is RcTextLayout && it.textId == marker.id)
    }
    if (start < 0) return null
    val end = endOfText(operations, start) ?: return null
    // The marker is also the address the document is found at.
    val room =
      when (val op = operations[start]) {
        is RcCoreText -> RcDocLayout(op.componentId, op.animationId, marker.id)
        is RcTextLayout -> RcDocLayout(op.componentId, op.animationId, marker.id)
        else -> return null
      }
    val child = placed.design.asChild(placed.text)
    val bytes = RcDocumentCodec.encode(child)
    val merged =
      container
        .copy(
          operations =
            operations.subList(0, start) +
              room +
              RcWidthModifier(RcDimensionType.FILL, RcFloatWord.literal(1f)) +
              operations.subList(end, operations.size),
        )
        .inlineEmbeddedDocuments { url -> bytes.takeIf { url == placed.marker } }
    // Left as it was: a document this merge has no way to take in, which a small player can't play.
    if (merged.operations.any { it is RcDocLayout }) return null
    return merged
      .naming(child, operations.indexOfFirst { it is RcRootLayout }, placed.rename)
      ?.let { named -> named.copy(operations = named.operations.filter { it != marker }) }
  }

  /** Where the text at [start] ends: all it may hold of its own is an empty [RcLayoutContent]. */
  private fun endOfText(operations: List<RcOperation>, start: Int): Int? {
    var open = 1
    for (index in start + 1 until operations.size) {
      when {
        operations[index] is RcLayoutContent -> open++
        operations[index].opcode == RcOpcodes.CONTAINER_END -> if (--open == 0) return index
      }
    }
    return null
  }

  /**
   * This document with the names of [child]'s values, whose definitions were merged in, in their
   * order, at [from]; null when they aren't there.
   */
  private fun RcDocument.naming(
    child: RcDocument,
    from: Int,
    rename: (String) -> String,
  ): RcDocument? {
    val names = child.operations.filterIsInstance<RcNamedVariable>().associateBy { it.id }
    val definitions =
      child.operations.takeWhile { it !is RcRootLayout }.filter { it !is RcNamedVariable }
    val named = operations.toMutableList()
    for ((index, definition) in definitions.withIndex().reversed()) {
      val merged = operations.getOrNull(from + index)
      if (merged == null || merged::class != definition::class) return null
      // A name with no constant (a size the document works out) is only its own.
      val variable = definition.constantId?.let(names::get) ?: continue
      named.add(
        from + index,
        RcNamedVariable(merged.constantId!!, variable.type, rename(variable.name)),
      )
    }
    return copy(operations = named)
  }

  /** The id of the constant this operation is, else null. */
  private val RcOperation.constantId: Int?
    get() =
      when (this) {
        is RcTextData -> id
        is RcFloatConstant -> id
        is RcIntegerConstant -> id
        is RcLongConstant -> id
        is RcColorConstant -> id
        else -> null
      }

  /**
   * This document as a child that takes the size its content has (with a canvas of its own it would
   * be laid out at that), its texts and pictures' addresses as [text] has them.
   */
  private fun RcDocument.asChild(text: (String) -> String): RcDocument =
    copy(
      header =
        header.copy(
          legacyWidth = 0,
          legacyHeight = 0,
          properties =
            if (!header.modern) header.properties
            else
              header.properties.filter {
                it.key != RcHeader.DOC_WIDTH && it.key != RcHeader.DOC_HEIGHT
              } + NO_SIZE,
        ),
      operations =
        operations
          .filter { it !is RcRootContentBehavior }
          .map {
            when {
              it is RcTextData -> it.copy(text = text(it.text))
              it is RcBitmapData && it.encoding == RcBitmapData.ENCODING_URL ->
                it.copy(data = text(it.data.decodeToString()).encodeToByteArray())
              else -> it
            }
          }
          .withRootContent(),
    )

  /**
   * These operations with what the root holds in a [RcLayoutContent], where the merge looks for it:
   * a captured document has it in the root itself, which is the last of its containers.
   */
  private fun List<RcOperation>.withRootContent(): List<RcOperation> {
    val root = indexOfFirst { it is RcRootLayout }
    if (root < 0 || getOrNull(root + 1) is RcLayoutContent) return this
    val end = indexOfLast { it.opcode == RcOpcodes.CONTAINER_END }
    if (end < root) return this
    return subList(0, root + 1) +
      RcLayoutContent(componentId = -1) +
      subList(root + 1, end) +
      this[end] +
      subList(end, size)
  }

  private val NO_SIZE =
    listOf(RcHeader.DOC_WIDTH, RcHeader.DOC_HEIGHT).map {
      RcHeaderProperty(it, RcHeaderValue.IntValue(0))
    }
}
