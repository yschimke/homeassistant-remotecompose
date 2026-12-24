package ee.schimke.terrazzo.car

import android.text.format.DateUtils
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.RowSection
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The open dashboard: under each of its headings, what can be tapped as a grid of buttons, then
 * what can only be read as rows. The first one ([page] 0) is the app's root; the rest of a
 * dashboard longer than the car draws at once is behind its "More" button.
 */
class DashboardScreen(carContext: CarContext, private val page: Int = 0) : Screen(carContext) {
  private val app = carContext.carApp
  private val home = app.carHome
  private var state = home.state.value
  private var unlocked = false

  init {
    lifecycleScope.launch {
      lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        combine(home.state, home.unlocked, ::Pair).distinctUntilChanged().collect { (now, open) ->
          unlocked = open
          if (now != state) {
            state = now
            invalidate()
          }
        }
      }
    }
  }

  override fun onGetTemplate(): Template {
    if (state.stage == CarHomeState.Stage.SignedOut) return app.signedOut(this)
    val groups = state.groups
    val problem = state.problem
    return when {
      groups == null && problem != null -> problem(problem)
      groups != null && groups.isEmpty() ->
        problem("This dashboard has nothing a car can show: only pictures, charts or text.")
      carContext.carAppApiLevel >= SECTIONS_API -> sections(groups)
      else -> grid(groups)
    }
  }

  private fun header(): Header =
    Header.Builder()
      .setStartHeaderAction(if (page == 0) Action.APP_ICON else Action.BACK)
      .setTitle(state.dashboard?.title?.ifBlank { null } ?: "Terrazzo")
      .apply {
        // Signing out is there too, so a home with one dashboard may need it.
        if (
          page == 0 &&
            (state.dashboards.size > 1 || app.accountRows(this@DashboardScreen).isNotEmpty())
        )
          addEndHeaderAction(
            Action.Builder()
              .setIcon(CarIcons.icon("view-dashboard-outline"))
              .setOnClickListener { screenManager.push(DashboardsScreen(carContext)) }
              .build(),
          )
      }
      .build()

  private fun askAction(): Action =
    Action.Builder()
      .setIcon(CarIcons.icon("microphone-message"))
      .setBackgroundColor(CarColor.PRIMARY)
      .setOnClickListener { screenManager.push(AskScreen(carContext)) }
      .build()

  /**
   * Keeps the dashboards' button while there's nothing to show, so another one can be opened. A
   * page after the first has gone when the dashboard behind it has changed.
   */
  private fun problem(text: String): Template =
    MessageTemplate.Builder(text)
      .setHeader(header())
      .setIcon(CarIcons.icon("home-alert-outline"))
      .build()

  private fun limit(): Int {
    val constraints = carContext.getCarService(ConstraintManager::class.java)
    return minOf(
      LONGEST_PAGE,
      constraints.getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID),
      constraints.getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST),
    )
  }

  private fun sections(groups: List<CarGroup>?): Template {
    val template = SectionedItemTemplate.Builder().setHeader(header())
    if (page == 0) template.addAction(askAction())
    if (groups == null) return template.setLoading(true).build()
    val stale = staleness()
    // The row that says so takes one of the places.
    val shown = carPage(groups, page, limit() - if (stale != null) 1 else 0)
    if (stale != null)
      template.addSection(
        RowSection.Builder()
          .addItem(
            Row.Builder()
              .setTitle("Not connected")
              .addText(stale)
              .setImage(CarIcons.icon("cloud-off-outline"), Row.IMAGE_TYPE_ICON)
              .build(),
          )
          .build(),
      )
    shown.groups.forEach { group ->
      val (buttons, readings) = group.tiles.partition { it.control != null }
      if (buttons.isNotEmpty())
        template.addSection(
          GridSection.Builder().setTitle(group.title).setItems(buttons.map(::gridItem)).build(),
        )
      if (readings.isNotEmpty())
        template.addSection(
          RowSection.Builder()
            // Said once: the buttons above have it.
            .setTitle(group.title.takeIf { buttons.isEmpty() })
            .setItems(readings.map(::row))
            .build(),
        )
    }
    if (shown.hasMore)
      template.addSection(
        RowSection.Builder()
          .addItem(
            if (page < LAST_PAGE)
              Row.Builder()
                .setTitle("More")
                .setImage(CarIcons.icon("dots-horizontal"), Row.IMAGE_TYPE_ICON)
                .setBrowsable(true)
                .setOnClickListener { screenManager.push(DashboardScreen(carContext, page + 1)) }
                .build()
            else Row.Builder().setTitle("This dashboard has more than fits in a car").build(),
          )
          .build(),
      )
    return template.build()
  }

  /** For a car that doesn't have sections yet: the same tiles in one grid, without headings. */
  private fun grid(groups: List<CarGroup>?): Template {
    val template = GridTemplate.Builder().setHeader(header())
    if (page == 0) template.addAction(askAction())
    if (groups == null) return template.setLoading(true).build()
    val stale = staleness()
    val shown = carPage(groups, page, limit() - if (stale != null) 1 else 0)
    val items = ItemList.Builder()
    if (stale != null)
      items.addItem(
        GridItem.Builder()
          .setTitle("Not connected")
          .setText(stale)
          .setImage(CarIcons.icon("cloud-off-outline"), GridItem.IMAGE_TYPE_ICON)
          .build(),
      )
    shown.groups.flatMap { it.tiles }.forEach { items.addItem(gridItem(it)) }
    if (shown.hasMore && page < LAST_PAGE)
      items.addItem(
        GridItem.Builder()
          .setTitle("More")
          .setImage(CarIcons.icon("dots-horizontal"), GridItem.IMAGE_TYPE_ICON)
          .setOnClickListener { screenManager.push(DashboardScreen(carContext, page + 1)) }
          .build(),
      )
    return template.setSingleList(items.build()).build()
  }

  private fun staleness(): String? {
    if (state.connected) return null
    val asOf = state.asOf ?: return "Showing what was last known"
    val time = DateUtils.formatDateTime(carContext, asOf, DateUtils.FORMAT_SHOW_TIME)
    return if (DateUtils.isToday(asOf)) "Showing your home as of $time"
    else
      "Showing your home as of " +
        DateUtils.formatDateTime(
          carContext,
          asOf,
          DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
        )
  }

  private fun CarTile.carIcon() = CarIcons.icon(icon, if (on) CarColor.YELLOW else CarColor.DEFAULT)

  private fun gridItem(tile: CarTile): GridItem {
    val item =
      GridItem.Builder().setTitle(tile.name).setImage(tile.carIcon(), GridItem.IMAGE_TYPE_ICON)
    // Not the template's own loading state: that takes the icon away, and the tile jumps.
    if (tile.entityId in state.pending) return item.setText("Sending…").build()
    item.setText(tile.value)
    tile.control?.let { control -> item.setOnClickListener { tapped(control) } }
    return item.build()
  }

  private fun row(tile: CarTile): Row =
    Row.Builder()
      .setTitle(tile.name)
      .addText(tile.value)
      .setImage(tile.carIcon(), Row.IMAGE_TYPE_ICON)
      .build()

  private fun tapped(control: CarControl) {
    when {
      !state.connected ->
        CarToast.makeText(carContext, "Not connected to your home", CarToast.LENGTH_SHORT).show()
      control.question != null || !unlocked ->
        screenManager.push(ConfirmScreen(carContext, control, locked = !unlocked))
      else -> lifecycleScope.launch { carContext.run(control) }
    }
  }

  private companion object {
    /** The car API that has [SectionedItemTemplate]. */
    const val SECTIONS_API = 8

    /** A car allows five steps in all, and a control on the last page still needs one to ask. */
    const val LAST_PAGE = 2
  }
}

/**
 * Starts over with a dashboard in place of every screen there is, after signing in or out: a car
 * expects a screen gone back to to look as it did, and the first one no longer would.
 */
fun ScreenManager.startOver(carContext: CarContext) {
  val before = screenStack.toList()
  push(DashboardScreen(carContext))
  before.forEach(::remove)
}

/** Runs [control], saying how it went where the tile won't. */
internal suspend fun CarContext.run(control: CarControl) {
  val failure = carApp.carHome.run(control)
  val said =
    failure
      ?: when (control.domain) {
        "scene",
        "script",
        "button",
        "input_button" -> "Done"
        else -> return
      }
  CarToast.makeText(this, said, CarToast.LENGTH_SHORT).show()
}

/** Android Automotive may allow a hundred items; a driver shouldn't have to scroll through them. */
internal const val LONGEST_PAGE = 24
