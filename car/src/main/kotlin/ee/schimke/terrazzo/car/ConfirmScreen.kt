package ee.schimke.terrazzo.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Asks before [control] runs, when it is one to ask about ([CarControl.question]) or while the
 * app's controls are [locked]. One question covers both, so opening the garage is two taps.
 */
class ConfirmScreen(
  carContext: CarContext,
  private val control: CarControl,
  private val locked: Boolean,
) : Screen(carContext) {
  private val home = carContext.carApp.carHome
  /** The connection the question is about: a yes to it is no yes to another home's door. */
  private val asked = home.session.value
  private var sent = false

  override fun onGetTemplate(): Template {
    val question = control.question ?: "${control.label}?"
    return MessageTemplate.Builder(
        if (locked) "$question Controls are locked, so this also unlocks them in Terrazzo."
        else question,
      )
      .setHeader(
        Header.Builder().setStartHeaderAction(Action.BACK).setTitle(control.label).build(),
      )
      .addAction(
        Action.Builder()
          .setTitle(control.verb)
          .setFlags(Action.FLAG_PRIMARY)
          .setBackgroundColor(CarColor.PRIMARY)
          .setOnClickListener(::confirmed)
          .build(),
      )
      .addAction(
        Action.Builder().setTitle("Cancel").setOnClickListener { screenManager.pop() }.build(),
      )
      .build()
  }

  private fun confirmed() {
    // A second tap while the first is on its way would send it twice.
    if (sent) return
    sent = true
    if (home.session.value !== asked) {
      screenManager.pop()
      CarToast.makeText(carContext, "The connection changed. Try again.", CarToast.LENGTH_LONG)
        .show()
      return
    }
    if (locked) home.unlock()
    // From the dashboard, which outlasts this screen and shows the tile working.
    screenManager.pop()
    screenManager.top.lifecycleScope.launch { carContext.run(control) }
  }
}
