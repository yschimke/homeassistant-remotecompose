package ee.schimke.terrazzo.car

import android.Manifest.permission.RECORD_AUDIO
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.OnClickListener
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import ee.schimke.terrazzo.core.speech.DeviceSpeechException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** Questions a driver may have, for a tap instead of the microphone. */
internal val CAR_QUESTIONS =
  listOf("Is everything closed?", "What's on right now?", "How warm is it inside?")

/**
 * Asking the home: it listens as soon as it can, and offers a few questions to tap. It keeps the
 * agent connected while it or the reply above it is open.
 */
class AskScreen(carContext: CarContext) : Screen(carContext) {
  private val agent = carContext.carApp.carAgent
  private val voice = carContext.carApp.carVoice(carContext)
  private var status: CarAgentStatus = CarAgentStatus.Connecting
  /** Opening this screen is asking to talk, once. */
  private var greeted = false

  init {
    lifecycleScope.launch {
      shown()
      agent.status.collect { now ->
        // Told once why it can't be asked: going back and in again asks anew, and a car allows
        // only so many changes on the way.
        if (now == status || status is CarAgentStatus.Unavailable) return@collect
        // The way back from a reply shows this list again, so a dropped connection leaves it be.
        if (status == CarAgentStatus.Ready && now == CarAgentStatus.Connecting) return@collect
        status = now
        invalidate()
        if (now == CarAgentStatus.Ready && !greeted) {
          greeted = true
          if (voice.canListen && voice.allowed && screenManager.top === this@AskScreen) talk()
        }
      }
    }
    lifecycle.addObserver(
      object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) = voice.close()
      },
    )
  }

  override fun onGetTemplate(): Template {
    val header =
      Header.Builder().setStartHeaderAction(Action.BACK).setTitle("Ask your home").build()
    return when (val now = status) {
      CarAgentStatus.Connecting -> ListTemplate.Builder().setHeader(header).setLoading(true).build()
      is CarAgentStatus.Unavailable ->
        MessageTemplate.Builder(now.reason)
          .setHeader(header)
          .setIcon(CarIcons.icon("message-off-outline"))
          .build()
      CarAgentStatus.Ready -> {
        val rows = ItemList.Builder()
        if (voice.canListen)
          rows.addItem(
            Row.Builder()
              .setTitle("Speak")
              .setImage(CarIcons.icon("microphone"), Row.IMAGE_TYPE_ICON)
              .setOnClickListener(
                if (voice.allowed) OnClickListener(::talk)
                else ParkedOnlyOnClickListener.create(::askForMicrophone),
              )
              .build(),
          )
        CAR_QUESTIONS.forEach { question ->
          rows.addItem(
            Row.Builder()
              .setTitle(question)
              .setImage(CarIcons.icon("message-question-outline"), Row.IMAGE_TYPE_ICON)
              .setOnClickListener { ask(question) }
              .build(),
          )
        }
        ListTemplate.Builder().setHeader(header).setSingleList(rows.build()).build()
      }
    }
  }

  private fun ask(question: String?) = screenManager.push(ReplyScreen(carContext, question, voice))

  private fun talk() = ask(null)

  /** The permission question shows on the phone or over the car's screen: only while parked. */
  private fun askForMicrophone() =
    carContext.requestPermissions(listOf(RECORD_AUDIO)) { granted, _ ->
      if (RECORD_AUDIO in granted) {
        invalidate()
        talk()
      } else toast("Terrazzo needs the microphone to hear you")
    }

  private fun toast(text: String) = CarToast.makeText(carContext, text, CarToast.LENGTH_LONG).show()
}

/**
 * Waits until this is the screen on show. An agent that is ready at once, or a microphone that
 * fails at once, would otherwise act on a screen that isn't there yet.
 */
private suspend fun Screen.shown() {
  lifecycle.withStarted {}
  yield()
}

/** Whether the driver has this screen in front of them, rather than the map or another app. */
private val Screen.onShow
  get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

/** Runs [work] only while this screen is on show: null when it goes, or had gone already. */
private suspend fun <T> Screen.whileShown(work: suspend () -> T): T? = coroutineScope {
  if (!onShow) return@coroutineScope null
  val working = async { work() }
  val watching = launch {
    lifecycle.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.STARTED) }
    working.cancel()
  }
  try {
    working.await()
  } catch (_: CancellationException) {
    ensureActive()
    null
  } finally {
    watching.cancel()
  }
}

/**
 * One question and its answer: [question], or what the person says when that is null. The answer is
 * read out, so the driver needn't look; the conversation goes on with "Ask again". Listening and
 * reading out stop when the driver turns to the map; the answer is on the screen when they return.
 */
class ReplyScreen(
  carContext: CarContext,
  private var question: String?,
  private val voice: CarVoice,
) : Screen(carContext) {
  private val agent = carContext.carApp.carAgent
  private val spoken = question == null
  private var reply: String? = null

  init {
    lifecycleScope.launch {
      shown()
      converse()
    }
  }

  private suspend fun converse() {
    val asked =
      question
        ?: try {
          whileShown { voice.listen() }
        } catch (e: DeviceSpeechException) {
          return giveUp(e.message.orEmpty())
        }
        ?: return if (onShow) giveUp("Didn't hear a question") else screenManager.remove(this)
    question = asked
    invalidate()
    val answer =
      try {
        agent.ask(asked) ?: "Your home didn't answer. Try again."
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        "Your home can't be reached right now. Try again."
      }
    reply = answer
    invalidate()
    try {
      whileShown { voice.speak(answer) }
    } catch (_: DeviceSpeechException) {
      // It is on the screen.
    }
  }

  /** Back to the prepared questions. */
  private fun giveUp(why: String) {
    CarToast.makeText(carContext, why, CarToast.LENGTH_LONG).show()
    screenManager.remove(this)
  }

  override fun onGetTemplate(): Template {
    val said = question
    val answer = reply
    val template =
      MessageTemplate.Builder(answer ?: said ?: "Listening. Ask about your home.")
        .setHeader(
          Header.Builder()
            .setStartHeaderAction(Action.BACK)
            .setTitle(if (answer != null && said != null) said else "Ask your home")
            .build(),
        )
    if (answer == null) return template.setLoading(true).build()
    return template
      .addAction(
        Action.Builder()
          .setTitle(if (spoken) "Ask again" else "Ask something else")
          .setFlags(Action.FLAG_PRIMARY)
          .setBackgroundColor(CarColor.PRIMARY)
          .setOnClickListener {
            // Back to the questions first: a car counts steps, and going back returns them.
            val screens = screenManager
            screens.pop()
            if (spoken) screens.push(ReplyScreen(carContext, null, voice))
          }
          .build(),
      )
      .build()
  }
}
