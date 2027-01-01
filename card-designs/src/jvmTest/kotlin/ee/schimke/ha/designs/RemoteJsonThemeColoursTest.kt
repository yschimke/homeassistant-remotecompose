@file:Suppress("RestrictedApi")

package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.rc.components.currentRemoteHaTheme
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Every colour token this compiler draws ([UiBuilderDesignCompiler.COLOR_TOKENS]) is declared in
 * the `ha-cards` catalog's Remote JSON theme (`ui-builder.policy.json`'s `remoteJson.colors`), as
 * the named colour it draws in the catalog's default theme and that colour's value — so the UI
 * builder's JSON export draws and re-themes a design that names one as the app does
 * (docs/REMOTE_JSON_RECIPES.md).
 */
val RemoteJsonThemeColoursTest by testSuite {
  testSuite("every token the compiler draws is the named colour the remote json theme declares") {
    for (token in UiBuilderDesignCompiler.COLOR_TOKENS) {
      test(token) {
        val (name, value) = drawn(token)
        val (declaredName, declaredValue) = declaredAs(token)
        assertEquals(declaredValue, value, "$token's value")
        if (name != null) assertEquals(declaredName, name, "$token's named colour")
        else
        // A constant (only `night`, which the compiler bakes per theme): no host sets the name the
        // policy gives it, which is the recipe book's own.
        assertEquals("__rc_ha_$token", declaredName, "$token is a constant")
      }
    }
  }
}

private val declared: JsonObject by lazy {
  Json.parseToJsonElement(File("../ha-cards-catalog/ui-builder.policy.json").readText())
    .jsonObject
    .getValue("remoteJson")
    .jsonObject
    .getValue("colors")
    .jsonObject
}

/** What the policy declares [token] as: its named colour and `#AARRGGBB` value. */
private fun declaredAs(token: String): Pair<String, String> {
  val colour = declared[token]?.jsonObject ?: error("`$token` is not in remoteJson.colors")
  return colour.getValue("name").jsonPrimitive.content to
    colour.getValue("value").jsonPrimitive.content
}

/**
 * [token] as the compiler draws it with no theme provided — the catalog's default (dark) theme,
 * `DefaultRemoteHaTheme` — captured: the named colour it writes and its default, or its constant
 * with a null name.
 */
private fun drawn(token: String): Pair<String?, String> {
  val bytes = runBlocking {
    captureCommonRemoteDocument(
      creationDisplayInfo = RemoteCreationDisplayInfo(16, 16, 160),
      encodePng = null,
      content = {
        val colour =
          requireNotNull(
            UiBuilderDesignCompiler.tokenColor(token, currentRemoteHaTheme(), dark = true),
          ) {
            token
          }
        RemoteBox(RemoteModifier.size(4.rdp).background(colour))
      },
    )
  }
  val operations = RcDocumentCodec.decode(bytes, RcWireLimits()).operations
  val background = operations.filterIsInstance<RcBackgroundModifier>().single()
  if (!background.usesColorId) {
    fun channel(word: RcFloatWord) = (word.value * 255f).roundToInt()
    val argb =
      (channel(background.alpha) shl 24) or
        (channel(background.red) shl 16) or
        (channel(background.green) shl 8) or
        channel(background.blue)
    return null to "#%08X".format(argb)
  }
  val constant =
    operations.filterIsInstance<RcColorConstant>().single { it.id == background.colorId }
  val name =
    operations
      .filterIsInstance<RcNamedVariable>()
      .single { it.type == RcNamedVariable.COLOR_TYPE && it.id == background.colorId }
      .name
      .substringAfter(':')
  return name to "#%08X".format(constant.argb)
}
