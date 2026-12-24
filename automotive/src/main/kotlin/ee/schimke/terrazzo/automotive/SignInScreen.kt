package ee.schimke.terrazzo.automotive

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.InputCallback
import androidx.car.app.model.Template
import androidx.car.app.model.signin.InputSignInMethod
import androidx.car.app.model.signin.SignInTemplate
import androidx.lifecycle.lifecycleScope
import ee.schimke.terrazzo.car.startOver
import kotlinx.coroutines.launch

/** Signing in, one field at a time as cars ask it, and only while parked. */
class SignInScreen(carContext: CarContext, private val signIn: CarSignIn) : Screen(carContext) {
  private enum class Step {
    Address,
    Username,
    Password,
  }

  private var step = Step.Address
  private var address = ""
  private var username = ""
  private var problem: String? = null
  private var working = false

  init {
    carContext.onBackPressedDispatcher.addCallback(
      this,
      object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
          problem = null
          if (step == Step.Address) {
            screenManager.pop()
          } else {
            step = Step.entries[step.ordinal - 1]
            invalidate()
          }
        }
      },
    )
  }

  override fun onGetTemplate(): Template {
    val input =
      InputSignInMethod.Builder(
          object : InputCallback {
            override fun onInputSubmitted(text: String) = submitted(text)
          },
        )
        .setHint(
          when (step) {
            Step.Address -> "Address, such as example.ui.nabu.casa"
            Step.Username -> "Username"
            Step.Password -> "Password"
          },
        )
        .setInputType(
          if (step == Step.Password) InputSignInMethod.INPUT_TYPE_PASSWORD
          else InputSignInMethod.INPUT_TYPE_DEFAULT,
        )
        .setShowKeyboardByDefault(true)
    when (step) {
      Step.Address -> if (address.isNotEmpty()) input.setDefaultValue(address)
      Step.Username -> if (username.isNotEmpty()) input.setDefaultValue(username)
      Step.Password -> Unit
    }
    problem?.let(input::setErrorMessage)
    return SignInTemplate.Builder(input.build())
      .setHeaderAction(Action.BACK)
      .setTitle("Sign in to Home Assistant")
      .setInstructions(
        when (step) {
          Step.Address -> "Your home's address. Away from home only its public one works."
          Step.Username -> "The account to use at $address"
          Step.Password -> "The password of $username"
        },
      )
      .setLoading(working)
      .build()
  }

  private fun submitted(text: String) {
    if (working) return
    problem = null
    when (step) {
      Step.Address -> {
        val typed = homeAddress(text)
        problem = if (typed == null) "That isn't an address" else signIn.problemWith(typed)
        if (typed != null && problem == null) {
          address = typed
          step = Step.Username
        }
      }
      Step.Username ->
        if (text.isBlank()) problem = "Enter a username"
        else {
          username = text.trim()
          step = Step.Password
        }
      Step.Password -> return finish(text)
    }
    invalidate()
  }

  private fun finish(password: String) {
    working = true
    invalidate()
    lifecycleScope.launch {
      problem = signIn.signIn(address, username, password)
      working = false
      if (problem == null) screenManager.startOver(carContext) else invalidate()
    }
  }
}
