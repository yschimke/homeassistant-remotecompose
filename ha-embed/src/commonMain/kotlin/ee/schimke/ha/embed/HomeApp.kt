package ee.schimke.ha.embed

/**
 * An app that shows part of a person's home, as its maker describes it.
 *
 * ```kotlin
 * val Wled = HomeApp(
 *   id = "wled",
 *   name = "WLED",
 *   scope = HomeScope(EntityRule(integration = "wled")),
 *   template = bundledTemplate,
 *   identity = AppIdentity("https://example.com/wled/", "com.example.wled://home-assistant"),
 * )
 * ```
 *
 * All of it stays in the app: no server is told which app this is, or what it looks for.
 */
class HomeApp(
  /** A short name for the app in files and addresses: lower case, `wled`. */
  val id: String,
  /** What people call it. */
  val name: String,
  /** What it may show and control. */
  val scope: HomeScope,
  /** What it looks for and shows: an [AppTemplate], as JSON. */
  val template: String,
  /** How Home Assistant knows the app when a person signs in. A desktop app's is not used. */
  val identity: AppIdentity,
  /** The icon of the dashboard a person can make to customise the app (`mdi:led-strip`). */
  val icon: String? = null,
  /**
   * Where newer card designs come from, or null to draw every card in the app itself. It is asked
   * for a kind of card, the same for every app, and never told what the home says.
   */
  val designServer: String? = "https://ha.coo.ee",
  /**
   * Where the app's maker keeps a newer [template], over https, if they want to change it there.
   */
  val templateUrl: String? = null,
  /** Hears what went wrong, for a developer. It never names a token or a state. */
  val log: (String) -> Unit = {},
) {
  init {
    require(Regex("[a-z][a-z0-9-]*").matches(id)) { "\"$id\": lower case letters, digits, dashes" }
    require(designServer == null || designServer.startsWith("https://")) {
      "designs come over https"
    }
    // Fails when the app is made, not when it is first offline.
    AppTemplate.parse(template, id)
  }

  /** The dashboard in Home Assistant that customises this app. */
  val dashboardPath: String = "app-$id"
}
