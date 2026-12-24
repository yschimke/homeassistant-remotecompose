package ee.schimke.ha.designs

import ee.schimke.ha.cards.CardDesignDocument
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.rc.CardDesignTemplates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * A card type migrates to a UI Builder card design only once its design draws what its converter
 * draws (server-owned-card-designs.md, "Migrating a card type"): for every library key of the type,
 * the design captured through the same harness gives the same bytes as the converter's template.
 *
 * There are some 17,000 keys, two captures each, so the check is split into [KeyParityShards]
 * classes that Gradle runs in parallel test JVMs (`maxParallelForks`,
 * card-designs/build.gradle.kts).
 */
abstract class CardDesignKeyParityShard(private val shard: Int) {

  private val context = RuntimeEnvironment.getApplication()

  @Test
  fun everyDesignDrawsEveryKeyOfItsTypeAsTheConverterDoes() {
    val keys =
      CheckedInCardDesigns.cardTypes.flatMap { cardType ->
        val keys = libraryKeys(cardType)
        assertTrue(keys.isNotEmpty(), "the library has $cardType keys")
        keys.map { cardType to it }
      }
    val mine = keys.filterIndexed { i, _ -> i % KeyParityShards == shard }
    println("shard $shard of $KeyParityShards: ${mine.size} of ${keys.size} library keys")
    val differing =
      mine
        .filterNot { (cardType, key) ->
          val design =
            requireNotNull(CheckedInCardDesigns.designFor(cardType)) { "no $cardType.uid" }
          val converter = CardDesignTemplates.capture(context, key)
          val fromDesign = CheckedInCardDesigns.captureDesign(context, key, design)
          converter.bytes.contentEquals(fromDesign.bytes)
        }
        .map { (cardType, key) -> "$cardType ${key.shape} ${key.theme}" }
    assertEquals(emptyList(), differing)
  }

  private fun libraryKeys(cardType: String): List<DesignKey> = libraryKeys.filter {
    it.cardType == cardType
  }

  private companion object {
    val libraryKeys: List<DesignKey> by lazy {
      CardDesignLibrary.librarySources()
        .flatMap { CardDesignLibrary.keysOf(it.card, it.snapshot) }
        .distinct()
    }
  }
}

/** How many [CardDesignKeyParityShard] classes there are. */
internal const val KeyParityShards = 4

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardDesignKeyParityShard0Test : CardDesignKeyParityShard(0)

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardDesignKeyParityShard1Test : CardDesignKeyParityShard(1)

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardDesignKeyParityShard2Test : CardDesignKeyParityShard(2)

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardDesignKeyParityShard3Test : CardDesignKeyParityShard(3)

/** Every checked-in design parses and validates. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardDesignDocumentParityTest {

  @Test
  fun everyCheckedInDesignCanBeDrawnHere() {
    val problems =
      CheckedInCardDesigns.DIRECTORY.listFiles { file -> file.extension == "uid" }!!.flatMap { file
          ->
          CardDesignDocument.parse(file.readText()).validate().map { "${file.name}: $it" }
        }
    assertEquals(emptyList(), problems)
  }
}
