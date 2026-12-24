package ee.schimke.terrazzo.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import ee.schimke.ha.rc.icons.HaIconMap

/**
 * The dashboards to choose from, [skipped] of them on the pages before, then what the app has to
 * say about the account.
 */
class DashboardsScreen(carContext: CarContext, private val skipped: Int = 0) : Screen(carContext) {
  private val home = carContext.carApp.carHome

  override fun onGetTemplate(): Template {
    val state = home.state.value
    val account = if (skipped == 0) carContext.carApp.accountRows(this) else emptyList()
    val limit =
      carContext
        .getCarService(ConstraintManager::class.java)
        .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        .coerceAtMost(LONGEST_PAGE)
    val rows = ItemList.Builder()
    val left = state.dashboards.drop(skipped)
    val room = limit - account.size
    val shown = if (left.size > room) left.take(room - 1) else left
    shown.forEach { dashboard ->
      rows.addItem(
        Row.Builder()
          .setTitle(dashboard.title.ifBlank { "Dashboard" })
          .apply { if (dashboard.key == state.dashboard?.key) addText("Open now") }
          .setImage(
            CarIcons.icon(HaIconMap.mdiName(dashboard.icon) ?: "view-dashboard"),
            Row.IMAGE_TYPE_ICON,
          )
          .setOnClickListener {
            home.open(dashboard)
            screenManager.popToRoot()
          }
          .build(),
      )
    }
    if (shown.size < left.size)
      rows.addItem(
        Row.Builder()
          .setTitle("More")
          .setImage(CarIcons.icon("dots-horizontal"), Row.IMAGE_TYPE_ICON)
          .setBrowsable(true)
          .setOnClickListener {
            screenManager.push(DashboardsScreen(carContext, skipped + shown.size))
          }
          .build(),
      )
    account.forEach(rows::addItem)
    return ListTemplate.Builder()
      .setHeader(Header.Builder().setStartHeaderAction(Action.BACK).setTitle("Dashboards").build())
      .setSingleList(rows.build())
      .build()
  }
}
