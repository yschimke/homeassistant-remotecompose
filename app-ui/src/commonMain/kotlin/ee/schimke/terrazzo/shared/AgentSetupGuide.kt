package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.dashboard.AgentChoice
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent

/** An AI provider the guide offers: its Home Assistant integration and where its key comes from. */
internal data class AgentProvider(
  val name: String,
  /** The integration's domain, which Home Assistant's "add integration" page takes. */
  val domain: String,
  val about: String,
  /** Where the person makes an API key; null when it needs none. */
  val keyUrl: String?,
  /** What to do on the integration's own form, once it is open in Home Assistant. */
  val inHomeAssistant: String,
)

internal val AGENT_PROVIDERS =
  listOf(
    AgentProvider(
      "Claude",
      "anthropic",
      "Needs an Anthropic API key. API use is billed separately from a Claude subscription.",
      "https://platform.claude.com/settings/keys",
      "Paste the key there.",
    ),
    AgentProvider(
      "ChatGPT",
      "openai_conversation",
      "Needs an OpenAI API key. API use is billed separately from a ChatGPT subscription.",
      "https://platform.openai.com/api-keys",
      "Paste the key there.",
    ),
    AgentProvider(
      "Gemini",
      "google_generative_ai_conversation",
      "Needs a Gemini API key from Google AI Studio.",
      "https://aistudio.google.com/apikey",
      "Paste the key there.",
    ),
    AgentProvider(
      "Ollama",
      "ollama",
      "Runs on your own computer, with no key. Pick a model that can use tools.",
      null,
      "Give it your Ollama address, then add a conversation agent to it with your model.",
    ),
  )

/** Home Assistant's page that starts adding the integration [domain], on the server [baseUrl]. */
internal fun addIntegrationUrl(baseUrl: String, domain: String): String =
  "${baseUrl.trimEnd('/')}/config/integrations/dashboard/add?domain=$domain"

/** What is still to do before the chat works ([agentSetupStep]). */
sealed interface AgentSetupStep {
  /** The Terrazzo integration isn't in this Home Assistant ([update]: it is, but too old). */
  data class Integration(val update: Boolean) : AgentSetupStep

  /** Only an administrator can do the rest, and this person isn't one. */
  data object AskAdministrator : AgentSetupStep

  /** No AI integration has a conversation agent yet: pick a provider and add it. */
  data object AddProvider : AgentSetupStep

  /** There are agents; pick the one the chat uses. */
  data class Choose(val agents: List<AgentOption>) : AgentSetupStep

  /** An integration without the guide's commands: finish on [path] in Home Assistant. */
  data class InHomeAssistant(val path: String) : AgentSetupStep
}

/**
 * The next step for [agent], or null when the chat is ready. [options] is what an administrator can
 * choose from, null for anyone else or from an integration too old to say.
 */
fun agentSetupStep(
  integration: TerrazzoIntegration?,
  agent: DashboardAgent,
  options: List<AgentOption>?,
): AgentSetupStep? =
  when {
    agent.chatAvailable -> null
    integration == TerrazzoIntegration.Absent -> AgentSetupStep.Integration(update = false)
    integration is TerrazzoIntegration.TooOld -> AgentSetupStep.Integration(update = true)
    options != null && options.isEmpty() -> AgentSetupStep.AddProvider
    options != null -> AgentSetupStep.Choose(options)
    agent.setupPath != null -> AgentSetupStep.InHomeAssistant(agent.setupPath.orEmpty())
    else -> AgentSetupStep.AskAdministrator
  }

internal const val INTEGRATION_GUIDE =
  "https://github.com/yschimke/homeassistant-remotecompose/blob/main/docs/HOME_ASSISTANT.md"

/**
 * Walks the person through getting an agent to chat with: the Terrazzo integration, an AI provider
 * added in Home Assistant (which keeps the key), then which agent to use and whether it may switch
 * devices. The host asks Home Assistant again as they come back from a page [onOpen] opened, so the
 * guide moves on by itself; [onCheck] is the same by hand.
 */
@Composable
fun AgentSetupGuide(
  step: AgentSetupStep,
  baseUrl: String,
  onOpen: (url: String) -> Unit,
  onChoose: (AgentChoice) -> Unit,
  onCheck: () -> Unit,
  modifier: Modifier = Modifier,
  /** Home Assistant is being asked, or is setting the chosen agent up. */
  busy: Boolean = false,
  problem: String? = null,
  /** Set when the chat already works and the person came to change the agent: back to it. */
  onBack: (() -> Unit)? = null,
) {
  Column(
    modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (onBack == null) SetupProgress(step)
    when (step) {
      is AgentSetupStep.Integration -> IntegrationStep(step.update, onOpen)
      AgentSetupStep.AskAdministrator -> {
        Heading("Ask an administrator")
        Body(
          "Nobody has set up a chat agent for this home yet. Someone who manages Home Assistant " +
            "can open this chat and follow the steps.",
        )
      }
      AgentSetupStep.AddProvider -> AddProviderStep(baseUrl, onOpen)
      is AgentSetupStep.Choose -> ChooseStep(step.agents, busy, onChoose, baseUrl, onOpen, onBack)
      is AgentSetupStep.InHomeAssistant -> {
        Heading("Set up a chat agent")
        Body("Choose a conversation agent for Terrazzo in Home Assistant, then come back here.")
        Button(onClick = { onOpen(baseUrl.trimEnd('/') + step.path) }) {
          Text("Open Home Assistant")
        }
      }
    }
    problem?.let {
      Text(
        it,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
      )
    }
    if (busy) CircularProgressIndicator()
    else if (step !is AgentSetupStep.Choose) LinkButton("Check again", onCheck)
  }
}

@Composable
private fun IntegrationStep(update: Boolean, onOpen: (String) -> Unit) {
  Heading(if (update) "Update Terrazzo in Home Assistant" else "Add Terrazzo to Home Assistant")
  Body(
    if (update)
      "The chat needs a newer Terrazzo integration than this Home Assistant has. Update it, " +
        "restart Home Assistant, then come back here."
    else
      "The chat runs through the Terrazzo integration, so your AI key stays in Home Assistant. " +
        "Install it, restart Home Assistant, then come back here.",
  )
  Button(onClick = { onOpen(INTEGRATION_GUIDE) }) { Text("How to install it") }
}

@Composable
private fun AddProviderStep(baseUrl: String, onOpen: (String) -> Unit) {
  var picked by rememberSaveable { mutableStateOf<String?>(null) }
  val provider = AGENT_PROVIDERS.firstOrNull { it.domain == picked }
  if (provider != null) {
    ProviderSteps(provider, baseUrl, onOpen, onBack = { picked = null })
    return
  }
  Heading("Choose who to chat with")
  Body("Home Assistant keeps the key; Terrazzo never sees it.")
  AGENT_PROVIDERS.forEach {
    OutlinedCard(onClick = { picked = it.domain }, modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(it.name, style = MaterialTheme.typography.titleMedium)
        Text(
          it.about,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
  Body("Added another provider to Home Assistant already? Give it a conversation agent.")
}

/** One provider, start to finish: its key, its integration, and back here. */
@Composable
private fun ProviderSteps(
  provider: AgentProvider,
  baseUrl: String,
  onOpen: (String) -> Unit,
  onBack: () -> Unit,
) {
  Heading("Add ${provider.name}")
  var number = 1
  provider.keyUrl?.let { url ->
    Instruction(number++, "Make an API key and copy it.")
    OutlinedButton(onClick = { onOpen(url) }) { Text("Get a key") }
  }
  Instruction(number++, "Add ${provider.name} to Home Assistant. ${provider.inHomeAssistant}")
  Button(onClick = { onOpen(addIntegrationUrl(baseUrl, provider.domain)) }) {
    Text("Add ${provider.name}")
  }
  Instruction(number, "Come back here. The next step shows by itself.")
  LinkButton("Choose another provider", onBack)
}

@Composable
private fun Instruction(number: Int, text: String) {
  Text("$number. $text", style = MaterialTheme.typography.bodyLarge)
}

/** The setup's parts, in order, as [SetupProgress] names them. */
internal val SETUP_PARTS = listOf("Terrazzo", "AI provider", "Agent")

/** Which of [SETUP_PARTS] [step] is in, or null for one outside the guide. */
internal fun setupPart(step: AgentSetupStep): Int? =
  when (step) {
    is AgentSetupStep.Integration -> 0
    AgentSetupStep.AddProvider -> 1
    is AgentSetupStep.Choose -> 2
    is AgentSetupStep.InHomeAssistant,
    AgentSetupStep.AskAdministrator -> null
  }

/** "Step 2 of 3", with what is done and what is left. */
@Composable
private fun SetupProgress(step: AgentSetupStep) {
  val current = setupPart(step) ?: return
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      "Step ${current + 1} of ${SETUP_PARTS.size}: ${SETUP_PARTS[current]}",
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.primary,
    )
    LinearProgressIndicator(
      progress = { (current + 1f) / SETUP_PARTS.size },
      modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    )
  }
}

@Composable
private fun ChooseStep(
  agents: List<AgentOption>,
  busy: Boolean,
  onChoose: (AgentChoice) -> Unit,
  baseUrl: String,
  onOpen: (String) -> Unit,
  onBack: (() -> Unit)?,
) {
  var picked by
    rememberSaveable(agents.map { it.agentId }) {
      mutableStateOf((agents.firstOrNull { it.chosen } ?: agents.first()).agentId)
    }
  var control by rememberSaveable { mutableStateOf(true) }
  var longerAnswers by rememberSaveable { mutableStateOf(true) }
  val agent = agents.firstOrNull { it.agentId == picked } ?: agents.first()
  // On for a first setup; someone who changes the agent sees how it is now.
  var stronger by
    rememberSaveable(agent.agentId) { mutableStateOf(agent.usesStronger || !agent.chosen) }
  Heading(if (onBack == null) "Choose the agent" else "Change agent")
  Column {
    agents.forEach { option ->
      Row(
        Modifier.fillMaxWidth()
          .selectable(option.agentId == picked, role = Role.RadioButton) { picked = option.agentId }
          .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        RadioButton(option.agentId == picked, onClick = null)
        Column {
          Text(option.name, style = MaterialTheme.typography.bodyLarge)
          option.model?.let {
            Text(
              it,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
  if (agent.control) Body("${agent.name} can already switch devices.")
  else
    Choice(
      control,
      "Let it switch devices",
      "Only the devices you share with Assist, at once and without asking. This applies " +
        "everywhere this agent is used.",
    ) {
      control = it
    }
  if (agent.shortAnswers)
    Choice(
      longerAnswers,
      "Allow longer answers",
      "Its limit is short and can cut off a dashboard it is drafting. Longer answers cost more. " +
        "This applies everywhere this agent is used.",
    ) {
      longerAnswers = it
    }
  agent.stronger?.let { bigger ->
    Choice(
      stronger,
      "Use $bigger for harder requests",
      "${agent.name} is on a small model, which is quick and cheap but gives up sooner. It keeps " +
        "everyday requests and passes on what it finds too hard. Those cost more.",
    ) {
      stronger = it
    }
  }
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(
      enabled = !busy,
      onClick = {
        onChoose(
          AgentChoice(
            agent.agentId,
            control = control && !agent.control,
            longerAnswers = longerAnswers && agent.shortAnswers,
            stronger = agent.stronger?.let { stronger },
          ),
        )
      },
    ) {
      Text("Use ${agent.name}")
    }
    onBack?.let { TextButton(onClick = it) { Text("Cancel") } }
  }
  LinkButton("Choose the devices shared with Assist") {
    onOpen("${baseUrl.trimEnd('/')}/config/voice-assistants/expose")
  }
}

/** A switch with what turning it on does. */
@Composable
private fun Choice(on: Boolean, title: String, detail: String, onChange: (Boolean) -> Unit) {
  Row(
    Modifier.fillMaxWidth()
      .toggleable(on, role = Role.Switch, onValueChange = onChange)
      .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(
        detail,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(on, onCheckedChange = null)
  }
}

/** A text button whose words line up with the text above it, not with its own touch area. */
@Composable
private fun LinkButton(text: String, onClick: () -> Unit) {
  TextButton(onClick, Modifier.offset(x = (-12).dp)) { Text(text) }
}

@Composable
private fun Heading(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.titleLarge,
    modifier = Modifier.semantics { heading() },
  )
}

@Composable
private fun Body(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}
