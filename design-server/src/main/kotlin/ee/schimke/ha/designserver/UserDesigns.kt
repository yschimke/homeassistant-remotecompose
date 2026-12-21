package ee.schimke.ha.designserver

import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.design.Sha256
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A design a person published from UI Builder: a manifest [entry] by `github:<login>`, private to
 * them until they [shared] it. [sourceDesignId] and [revision] say which UI Builder design and
 * revision it was exported from; its entry's [DesignEntry.designId] is `user:<sourceDesignId>`, so
 * every key published from one UI Builder design is one design to a client. A Wear widget design
 * made from a card design names that design's blob in [wearOf], and is shared, unshared and
 * replaced with it. Its [readsAmbient] says whether it reads the watch's ambient flag
 * (docs/architecture/ambient-mode.md): one that doesn't keeps its interactive look on an always-on
 * watch. Null for a card design, and for a Wear widget design published before it was recorded.
 */
@Serializable
data class UserDesign(
  val entry: DesignEntry,
  val shared: Boolean = false,
  val sourceDesignId: String? = null,
  val revision: Long? = null,
  val publishedAtEpochMs: Long = 0,
  val wearOf: String? = null,
  val readsAmbient: Boolean? = null,
  val compilerVersion: Int = 0,
  val refusal: LiveDesignRefusal? = null,
) {
  /**
   * [entry] as the manifest serves it: with its design id, which an entry published before ids
   * existed lacks, from the UI Builder design it was exported from.
   */
  val served: DesignEntry
    get() =
      if (entry.designId != null || sourceDesignId == null) entry
      else entry.copy(designId = DesignEntry.userDesignId(sourceDesignId))
}

/**
 * A UI Builder design this server created for [login] (from the app's card studio, a seeded schema
 * or a fork) and shared with them: theirs to publish, though UI Builder records the server as its
 * owner. [cardType] is the card it was seeded for, when it was seeded for one; [handoff] the card
 * studio handoff that opened it, which the app holds for the card it opened it from.
 */
@Serializable
data class MadeDesign(
  val designId: String,
  val login: String,
  val cardType: String? = null,
  val createdAtEpochMs: Long = 0,
  val handoff: String? = null,
)

/**
 * One publication: [author]'s designs for one card [key] in every theme of its card style (the key
 * with its theme set to its card style, [DesignKey.cardStyle]), under one variant, for one [device]
 * match: what a publish replaces as a whole. It keeps the last [UserDesignStore.MAX_HISTORY]
 * revisions published to it ([history], oldest first), so a bad one can be undone
 * ([UserDesignStore.restore]).
 *
 * [pinned] when it stays where it is: published at an explicit UI Builder revision, or restored to
 * an earlier one. [LiveDesigns] brings only an unpinned publication up to UI Builder's latest
 * revision; publishing without a revision, or [UserDesignStore.follow], unpins it again.
 *
 * [id] names it in the routes: derived from its author, key and device, so it is stable across
 * revisions and two publications of the very same bytes (another variant or device) never share it.
 */
@Serializable
data class Publication(
  val author: String,
  val key: DesignKey,
  val device: DeviceMatch? = null,
  val pinned: Boolean = false,
  val history: List<PublishedRevision> = emptyList(),
) {
  val id: String
    get() = UserDesignStore.publicationId(author, key, device)
}

/**
 * One revision a [Publication] served: every copy it published (each theme's card design and the
 * Wear widget designs made from them), whose blobs stay in the store, so restoring it re-exports
 * nothing. [id] is derived from the UI Builder design, its revision and the copies' hashes, so the
 * same revision published twice is one entry.
 */
@Serializable
data class PublishedRevision(
  val id: String,
  val sourceDesignId: String? = null,
  val revision: Long? = null,
  val publishedAtEpochMs: Long = 0,
  val designs: List<UserDesign> = emptyList(),
)

@Serializable
private data class UserDesignIndex(
  /** Bumped on every change, so a manifest that folds these in can raise its serial. */
  val revision: Long = 0,
  val designs: List<UserDesign> = emptyList(),
  /**
   * Bumped on every change to the shared set, so the manifest everyone sees can raise its serial
   * without counting private publishes. Null in an index written before it existed: read as
   * [revision], which every earlier anonymous serial was built from, so it never steps back.
   */
  val sharedRevision: Long? = null,
  /** The UI Builder designs this server made for people, newest last. */
  val made: List<MadeDesign> = emptyList(),
  /**
   * Each publication's kept revisions and whether it is pinned. A publication published before
   * these were recorded has none: it follows UI Builder's latest revision, and its current copy
   * becomes its first kept revision when it is next published.
   */
  val publications: List<Publication> = emptyList(),
)

/**
 * The designs people published, on disk under [dir]: `index.json` and content-addressed
 * `blobs/<sha256>.rc`. The one writable store the server keeps; the library stays read-only. Writes
 * are serialized and replace the index atomically.
 */
class UserDesignStore(
  private val dir: File,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val json = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
  }
  private val indexFile = File(dir, "index.json")

  @Volatile
  private var index: UserDesignIndex =
    indexFile
      .takeIf { it.isFile }
      ?.let { json.decodeFromString(UserDesignIndex.serializer(), it.readText()) }
      ?: UserDesignIndex()

  /** Changes so far: folded into the served manifest's serial. */
  val revision: Long
    get() = index.revision

  /** Changes to the shared designs so far: folded into the anonymous manifest's serial. */
  val sharedRevision: Long
    get() = index.sharedRevision ?: index.revision

  /** [login]'s designs, newest first. */
  fun designs(login: String): List<UserDesign> =
    index.designs
      .filter { it.entry.author == authorOf(login) }
      .sortedByDescending { it.publishedAtEpochMs }

  /** The person this server made UI Builder design [designId] for, or null. */
  fun madeFor(designId: String): String? = index.made.firstOrNull { it.designId == designId }?.login

  /** The UI Builder designs this server made for [login], newest first. */
  fun made(login: String): List<MadeDesign> =
    index.made.filter { it.login == login }.sortedByDescending { it.createdAtEpochMs }

  /**
   * Record that UI Builder design [designId] was made for [login] (and shared with them). It
   * changes no manifest, so neither revision moves. At most [MAX_MADE] are kept per person, the
   * oldest dropped first.
   */
  @Synchronized
  fun recordMade(
    login: String,
    designId: String,
    cardType: String? = null,
    handoff: String? = null,
  ) {
    val mine = index.made.filter { it.login == login && it.designId != designId }
    val others = index.made.filter { it.login != login }
    val next =
      index.copy(
        made =
          others +
            (mine + MadeDesign(designId, login, cardType, clock(), handoff)).takeLast(MAX_MADE),
      )
    write(next)
  }

  /** Every design its author shared. */
  fun shared(): List<UserDesign> = index.designs.filter { it.shared }

  /** The entry of a published design whose blob is [sha256], or null. */
  fun entry(sha256: String): DesignEntry? =
    index.designs.firstOrNull { it.entry.sha256 == sha256 }?.entry

  /** A published blob's bytes, or null. */
  fun blob(sha256: String): ByteArray? {
    if (!SHA.matches(sha256)) return null
    return File(dir, "blobs/$sha256.rc").takeIf { it.isFile }?.readBytes()
  }

  /**
   * Publish [bytes] as [login]'s design for [key], replacing their earlier design for the same key.
   * Stays private, or keeps the replaced design's sharing.
   */
  @Synchronized
  fun publish(
    login: String,
    key: DesignKey,
    bytes: ByteArray,
    slots: Int,
    sourceDesignId: String?,
    revision: Long?,
    device: DeviceMatch? = null,
    title: String? = null,
    compilerVersion: Int = 0,
  ): UserDesign {
    val sha = Sha256.hex(bytes)
    writeAtomically(File(dir, "blobs/$sha.rc"), bytes)
    val author = authorOf(login)
    val replaced =
      index.designs.firstOrNull {
        it.entry.author == author && it.entry.key == key && it.entry.device == device
      }
    // Replacing a publication published before history was kept: what it served is its first kept
    // revision. (A publish adding a theme's copy to one recorded below replaces nothing.)
    val slot = Slot(author, slotKey(key), device)
    val publications =
      if (replaced == null || index.publications.any { slot.matches(it) }) index.publications
      else
        index.publications +
          Publication(author, slot.key, device, history = listOf(snapshot(current(slot))))
    val design =
      UserDesign(
        entry =
          DesignEntry(
            key = key,
            sha256 = sha,
            bytes = bytes.size,
            slots = slots,
            author = author,
            device = device,
            // One id for every key the UI Builder design is published under.
            designId = sourceDesignId?.let(DesignEntry::userDesignId),
            title = title,
          ),
        shared = replaced?.shared ?: false,
        sourceDesignId = sourceDesignId,
        revision = revision,
        publishedAtEpochMs = clock(),
        compilerVersion = compilerVersion,
      )
    save(
      index.designs.filterNot { it === replaced } + design,
      sharedChanged = design.shared,
      publications = publications,
    )
    return design
  }

  /**
   * Record what the publication of [card] (the copy a publish just stored, every theme and Wear
   * widget of it stored too) serves now as its newest kept revision, pinned or following UI
   * Builder's latest as [pinned] says. At most [MAX_HISTORY] are kept, the oldest dropped first;
   * the same revision published again moves to the end rather than being kept twice.
   */
  @Synchronized
  fun record(login: String, card: UserDesign, pinned: Boolean) {
    val slot = slotOf(card) ?: return
    val designs = current(slot)
    if (designs.isEmpty()) return
    val entry = snapshot(designs)
    val earlier = index.publications.firstOrNull { slot.matches(it) }
    val publication =
      Publication(
        author = slot.author,
        key = slot.key,
        device = slot.device,
        pinned = pinned,
        history =
          (earlier?.history.orEmpty().filterNot { it.id == entry.id } + entry).takeLast(
            MAX_HISTORY,
          ),
      )
    // Changes no manifest: the designs it records were saved as they were published.
    write(
      index.copy(publications = index.publications.filterNot { slot.matches(it) } + publication),
    )
  }

  /**
   * [login]'s publications, one for each card key, variant and device match they serve, newest
   * first. One published before history was kept has no record yet: it follows the latest and has
   * no earlier revisions.
   */
  fun publications(login: String): List<Publication> =
    designs(login)
      .filter { it.wearOf == null }
      .mapNotNull { slotOf(it) }
      .distinct()
      .map { slot ->
        index.publications.firstOrNull { slot.matches(it) }
          ?: Publication(slot.author, slot.key, slot.device)
      }

  /** [login]'s publication [id] ([Publication.id]), or null when they serve none by that id. */
  fun publicationById(login: String, id: String): Publication? =
    publications(login).firstOrNull { it.id == id }

  /**
   * The publication [design] (one of its card designs, or a Wear widget design made from one)
   * belongs to, or null when it is no longer stored.
   */
  fun publicationOf(design: UserDesign): Publication? {
    val card =
      if (design.wearOf == null) design
      else index.designs.firstOrNull { cardOf(design, it) } ?: return null
    val slot = slotOf(card) ?: return null
    return index.publications.firstOrNull { slot.matches(it) }
      ?: Publication(slot.author, slot.key, slot.device)
  }

  /** [login]'s publication of [key] (any theme of its card style) for [device], as it is now. */
  fun publication(login: String, key: DesignKey, device: DeviceMatch?): Publication {
    val slot = Slot(authorOf(login), slotKey(key), device)
    return index.publications.firstOrNull { slot.matches(it) }
      ?: Publication(slot.author, slot.key, slot.device)
  }

  /**
   * What [publication] serves now: its card designs, and the Wear widget designs made from them.
   */
  fun current(publication: Publication): List<UserDesign> =
    current(Slot(publication.author, publication.key, publication.device))

  /** The id of the kept revision [publication] serves now, or null when none of them is. */
  fun currentRevisionId(publication: Publication): String? {
    val designs = current(Slot(publication.author, publication.key, publication.device))
    if (designs.isEmpty()) return null
    return snapshot(designs).id.takeIf { id -> publication.history.any { it.id == id } }
  }

  /**
   * Whether [login]'s publication of [key] (in any theme of its card style) for [device] is pinned,
   * so [LiveDesigns] leaves it at its revision.
   */
  fun pinned(login: String, key: DesignKey, device: DeviceMatch?): Boolean {
    val slot = Slot(authorOf(login), slotKey(key), device)
    return index.publications.firstOrNull { slot.matches(it) }?.pinned == true
  }

  /**
   * Whether [login]'s publication of [key] (a design's own key, in one of its themes: not
   * [slotKey]'s, which another [slotKey] would read as Classic) for [device] follows UI Builder
   * design [designId]'s latest revision: not pinned, and serving that design (or nothing). What a
   * live publish checks before it stores.
   */
  @Synchronized
  fun follows(login: String, key: DesignKey, device: DeviceMatch?, designId: String): Boolean {
    val slot = Slot(authorOf(login), slotKey(key), device)
    if (index.publications.firstOrNull { slot.matches(it) }?.pinned == true) return false
    return current(slot).all { it.sourceDesignId == designId }
  }

  /**
   * Serve kept revision [revisionId] of [login]'s publication [publicationId] again, in place of
   * what it serves now (every theme's copy and their Wear widgets), each key shared as it is now,
   * and pin it there so [LiveDesigns] doesn't publish the latest over it. Returns its first card
   * design, or null when there is no such publication or kept revision.
   */
  @Synchronized
  fun restore(login: String, publicationId: String, revisionId: String): UserDesign? {
    val publication = publicationById(login, publicationId) ?: return null
    val slot = Slot(publication.author, publication.key, publication.device)
    val target = publication.history.firstOrNull { it.id == revisionId } ?: return null
    val replaced = current(slot)
    // Each key keeps the sharing it has now (one theme shared, another not); a key it doesn't serve
    // now stays private, and a Wear widget design is shared as its card is.
    val sharedByKey = replaced.associate { it.entry.key to it.shared }
    val now = clock()
    val cards =
      target.designs
        .filter { it.wearOf == null }
        .map { it.copy(shared = sharedByKey[it.entry.key] ?: false, publishedAtEpochMs = now) }
    val wear =
      target.designs
        .filter { it.wearOf != null }
        .map { design ->
          val card = cards.firstOrNull { cardOf(design, it) }
          design.copy(
            shared = sharedByKey[design.entry.key] ?: card?.shared ?: false,
            publishedAtEpochMs = now,
          )
        }
    val restored = cards + wear
    save(
      index.designs.filterNot { it in replaced } + restored,
      sharedChanged = (replaced + restored).any { it.shared },
      publications =
        index.publications.map { if (slot.matches(it)) it.copy(pinned = true) else it },
    )
    return restored.firstOrNull { it.wearOf == null }
  }

  /**
   * Unpin [login]'s publication [publicationId], so [LiveDesigns] brings it to UI Builder's latest
   * revision again. Returns it, or null when they serve none by that id.
   */
  @Synchronized
  fun follow(login: String, publicationId: String): Publication? {
    val found = publicationById(login, publicationId) ?: return null
    val earlier = index.publications.firstOrNull { it == found }
    if (earlier == null || !earlier.pinned) return found
    val followed = earlier.copy(pinned = false)
    write(
      index.copy(publications = index.publications.map { if (it === earlier) followed else it }),
    )
    return followed
  }

  /** One publication's identity: its author, its key in its card style, and its device match. */
  private data class Slot(val author: String, val key: DesignKey, val device: DeviceMatch?) {
    fun matches(publication: Publication) =
      publication.author == author && publication.key == key && publication.device == device

    fun holds(design: UserDesign) =
      design.wearOf == null &&
        design.entry.author == author &&
        slotKey(design.entry.key) == key &&
        design.entry.device == device
  }

  private fun slotOf(card: UserDesign): Slot? =
    if (card.wearOf != null) null
    else Slot(card.entry.author, slotKey(card.entry.key), card.entry.device)

  /**
   * What [slot] serves now: its card designs, and the Wear widget designs made from them. A Wear
   * widget design is matched by its card's key and device as well as its hash, since another
   * variant or device match can publish the very same bytes.
   */
  private fun current(slot: Slot): List<UserDesign> {
    val cards = index.designs.filter { slot.holds(it) }
    return cards +
      index.designs.filter { wear ->
        wear.entry.author == slot.author && cards.any { cardOf(wear, it) }
      }
  }

  /** Whether Wear widget design [wear] was made from card design [card]: hash, key and device. */
  private fun cardOf(wear: UserDesign, card: UserDesign): Boolean {
    val container = wear.entry.key.container ?: return false
    return wear.wearOf != null &&
      card.wearOf == null &&
      wear.wearOf == card.entry.sha256 &&
      card.entry.author == wear.entry.author &&
      card.entry.device == wear.entry.device &&
      card.entry.key.forWearWidget(container) == wear.entry.key
  }

  private fun snapshot(designs: List<UserDesign>): PublishedRevision {
    val card = designs.firstOrNull { it.wearOf == null } ?: designs.first()
    val id =
      Sha256.hex(
          (listOf(card.sourceDesignId.orEmpty(), card.revision?.toString().orEmpty()) +
              designs.map { it.entry.sha256 }.sorted())
            .joinToString("|")
            .encodeToByteArray(),
        )
        .take(16)
    return PublishedRevision(
      id = id,
      sourceDesignId = card.sourceDesignId,
      revision = card.revision,
      publishedAtEpochMs = designs.maxOf { it.publishedAtEpochMs },
      designs = designs,
    )
  }

  /**
   * Replace [login]'s Wear widget designs made from [card] (a design they just published) with
   * [wear], by container: the same key on the Wear widget surface, shared as [card] is. A container
   * missing from [wear] drops the earlier design for it, so a watch never draws a stale one.
   */
  @Synchronized
  fun publishWear(login: String, card: UserDesign, wear: Map<String, ByteArray>) {
    val author = authorOf(login)
    val keys = DesignKey.WEAR_CONTAINERS.map { card.entry.key.forWearWidget(it) }.toSet()
    val replaced =
      index.designs.filter {
        it.entry.author == author && it.entry.key in keys && it.entry.device == card.entry.device
      }
    if (replaced.isEmpty() && wear.isEmpty()) return
    val added = wear.map { (container, bytes) ->
      val sha = Sha256.hex(bytes)
      writeAtomically(File(dir, "blobs/$sha.rc"), bytes)
      card.copy(
        entry =
          card.entry.copy(
            key = card.entry.key.forWearWidget(container),
            sha256 = sha,
            bytes = bytes.size,
          ),
        wearOf = card.entry.sha256,
        readsAmbient = readsHostAmbient(bytes),
      )
    }
    save(
      index.designs.filterNot { it in replaced } + added,
      sharedChanged = card.shared || replaced.any { it.shared },
    )
  }

  /**
   * Share or unshare [login]'s design [sha256] together with its card design and the Wear widget
   * designs made from that (one group, whichever of them is picked); null when they have none by
   * that hash.
   */
  @Synchronized
  fun share(login: String, sha256: String, shared: Boolean): UserDesign? {
    val author = authorOf(login)
    val target =
      index.designs.firstOrNull { it.entry.author == author && it.entry.sha256 == sha256 }
        ?: return null
    val card = target.wearOf ?: target.entry.sha256
    fun inGroup(design: UserDesign) =
      design.entry.author == author && (design.entry.sha256 == card || design.wearOf == card)
    save(
      index.designs.map { if (inGroup(it)) it.copy(shared = shared) else it },
      sharedChanged = true,
    )
    return target.copy(shared = shared)
  }

  private fun save(
    designs: List<UserDesign>,
    sharedChanged: Boolean,
    publications: List<Publication> = index.publications,
  ) {
    write(
      index.copy(
        revision = index.revision + 1,
        designs = designs,
        sharedRevision = sharedRevision + if (sharedChanged) 1 else 0,
        publications = publications,
      ),
    )
  }

  private fun write(next: UserDesignIndex) {
    writeAtomically(
      indexFile,
      json.encodeToString(UserDesignIndex.serializer(), next).encodeToByteArray(),
    )
    index = next
  }

  private fun writeAtomically(target: File, bytes: ByteArray) {
    val parent = requireNotNull(target.parentFile).apply { mkdirs() }
    val tmp = File.createTempFile("${target.name}.", ".tmp", parent)
    try {
      tmp.writeBytes(bytes)
      Files.move(
        tmp.toPath(),
        target.toPath(),
        StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE,
      )
    } finally {
      tmp.delete()
    }
  }

  companion object {
    private val SHA = Regex("[0-9a-f]{64}")
    private const val MAX_MADE = 200

    /**
     * How many revisions each publication keeps ([Publication.history]): enough to step back over a
     * run of bad edits, few enough that a person's index stays small. Their blobs are kept too.
     */
    const val MAX_HISTORY = 10

    fun authorOf(login: String): String = "github:$login"

    /** [key] in its card style rather than one theme: every theme's copy is one publication. */
    fun slotKey(key: DesignKey): DesignKey =
      // Already one (its theme a bare style name, which [DesignKey.cardStyle] reads as Classic).
      if (':' !in key.theme) key else key.copy(theme = key.cardStyle)

    /** [Publication.id]: a short hash of its author, key in its card style and device match. */
    fun publicationId(author: String, key: DesignKey, device: DeviceMatch?): String =
      Sha256.hex(
          listOf(
              author,
              Json.encodeToString(DesignKey.serializer(), key),
              device?.let { Json.encodeToString(DeviceMatch.serializer(), it) }.orEmpty(),
            )
            .joinToString("\n")
            .encodeToByteArray(),
        )
        .take(16)
  }
}
