package ee.schimke.terrazzo.assistant

import androidx.appfunctions.metadata.AppFunctionArrayTypeMetadata
import androidx.appfunctions.metadata.AppFunctionBooleanTypeMetadata
import androidx.appfunctions.metadata.AppFunctionComponentsMetadata
import androidx.appfunctions.metadata.AppFunctionIntTypeMetadata
import androidx.appfunctions.metadata.AppFunctionObjectTypeMetadata
import androidx.appfunctions.metadata.AppFunctionParameterMetadata
import androidx.appfunctions.metadata.AppFunctionReferenceTypeMetadata
import androidx.appfunctions.metadata.AppFunctionStringTypeMetadata
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

/** How another app's function reads to a Home Assistant agent, and which ones count as reads. */
val PhoneFunctionShapesTest by testSuite {
  for (id in
    listOf(
      "getBatteryDeviceState",
      "com.google.android.apps.wellbeing.appfunctions.WellbeingFunctions#getWellbeingDeviceState",
      "com.google.android.gms.appfunctions.ota.OtaStatus#isSystemUpToDate",
      "listAlarms",
      "find",
      "searchNotes",
    )) {
    test("$id only reads") { assertEquals(true, PhoneFunctionShapes.reads(id)) }
  }

  for (id in
    listOf(
      "setDeviceStateItem",
      "com.google.android.gms.appfunctions.wallet.AddCardToWalletFunction#addCardToWallet",
      "com.google.android.gms.appfunctions.fastpair.AncControl#setAncState",
      "launchBackupSettings",
      "openHelpService",
      // A read's letters at the start of another word.
      "issueRefund",
      "listenForCommands",
      "getaway",
      "",
    )) {
    test("'$id' counts as a change") { assertEquals(false, PhoneFunctionShapes.reads(id)) }
  }

  test("parameters list each name with its type, whether required and what it is for") {
    val parameters =
      listOf(
        AppFunctionParameterMetadata("query", true, AppFunctionStringTypeMetadata(false), "Words"),
        AppFunctionParameterMetadata("limit", false, AppFunctionIntTypeMetadata(true)),
        AppFunctionParameterMetadata(
          "tags",
          false,
          AppFunctionArrayTypeMetadata(AppFunctionStringTypeMetadata(false), false),
        ),
      )
    assertEquals(
      Json.parseToJsonElement(
        """
        |[{"name":"query","required":true,"description":"Words","type":"string"},
        |{"name":"limit","required":false,"type":"integer"},
        |{"name":"tags","required":false,"type":"array","items":{"type":"string"}}]
        """
          .trimMargin(),
      ),
      PhoneFunctionShapes.parameters(parameters, AppFunctionComponentsMetadata()),
    )
  }

  test("a named type is opened, two levels down, then only its fields are named") {
    val leaf =
      AppFunctionObjectTypeMetadata(
        mapOf("on" to AppFunctionBooleanTypeMetadata(false)),
        listOf("on"),
        "Leaf",
        false,
      )
    val middle = AppFunctionObjectTypeMetadata(mapOf("leaf" to leaf), emptyList(), "Middle", false)
    val top = AppFunctionObjectTypeMetadata(mapOf("middle" to middle), emptyList(), "Top", false)
    val components = AppFunctionComponentsMetadata(mapOf("Top" to top))
    assertEquals(
      Json.parseToJsonElement(
        """
        |[{"name":"params","required":true,"type":"object","properties":{"middle":
        |{"type":"object","properties":{"leaf":{"type":"object","fields":["on"]}}}}}]
        """
          .trimMargin(),
      ),
      PhoneFunctionShapes.parameters(
        listOf(
          AppFunctionParameterMetadata(
            "params",
            true,
            AppFunctionReferenceTypeMetadata("Top", false),
          ),
        ),
        components,
      ),
    )
  }

  test("a reference to a type the app didn't describe stays unsupported") {
    assertEquals(
      Json.parseToJsonElement("""{"type":"unsupported"}"""),
      PhoneFunctionShapes.shape(
        AppFunctionReferenceTypeMetadata("Missing", false),
        AppFunctionComponentsMetadata(),
        2,
      ),
    )
  }
}
