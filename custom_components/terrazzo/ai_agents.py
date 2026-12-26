"""The AI integrations' conversation agents (Anthropic, OpenAI, Google Gemini, Ollama, …) and the AI
tools each has on, kept in the agent's own options. Terrazzo's setup form (`config_flow.py`) and the
apps' guided setup (`terrazzo/agent/options`, `terrazzo/agent/choose` in `dashboard_agent.py`) both
list and change them here.
"""
from dataclasses import dataclass

from homeassistant import config_entries
from homeassistant.helpers import entity_registry as er

from . import onboarding
from .llm_tools import API_ID

LLM_HASS_API = "llm_hass_api"


@dataclass(frozen=True)
class AiAgent:
    """An AI integration's conversation agent: its entity, and the subentry that keeps its APIs."""

    entity_id: str
    label: str
    entry: config_entries.ConfigEntry
    subentry: object

    @property
    def apis(self):
        return self.subentry.data.get(LLM_HASS_API)

    @property
    def tools_on(self):
        return onboarding.has_api(self.apis, API_ID)

    @property
    def short_answers(self):
        """Whether its replies are kept short, and [async_change] can let them be longer."""
        return onboarding.short_answers(self.entry.domain, self.subentry.data)


def async_list(hass):
    """Every AI integration's conversation agent: the `conversation` subentries that have an agent
    entity, by label."""
    registry = er.async_get(hass)
    found = []
    for entry in hass.config_entries.async_entries():
        subentries = getattr(entry, "subentries", None) or {}
        conversations = {
            sub_id: sub for sub_id, sub in subentries.items() if sub.subentry_type == "conversation"
        }
        if not conversations:
            continue
        for entity in er.async_entries_for_config_entry(registry, entry.entry_id):
            subentry = conversations.get(getattr(entity, "config_subentry_id", None))
            if entity.domain != "conversation" or subentry is None:
                continue
            label = subentry.title if subentry.title == entry.title else f"{subentry.title} ({entry.title})"
            found.append(AiAgent(entity.entity_id, label, entry, subentry))
    return sorted(found, key=lambda agent: agent.label.casefold())


def async_change(hass, agent, changes, longer_answers=False):
    """Turns each API in [changes] (`{api_id: on}`) on or off in [agent]'s own options, keeping its
    others, and with [longer_answers] raises a short limit on its replies. The AI integration reloads the agent itself, once; nothing is written when nothing
    changes."""
    apis = before = onboarding.api_list(agent.apis)
    for api_id, on in changes.items():
        if onboarding.has_api(apis, api_id) != on:
            apis = onboarding.apis_with(apis, api_id, on)
    longer = longer_answers and agent.short_answers
    if apis == before and not longer:
        return
    data = {key: value for key, value in agent.subentry.data.items() if key != LLM_HASS_API}
    if apis:
        data[LLM_HASS_API] = apis
    if longer:
        data = onboarding.longer_answers(data)
    hass.config_entries.async_update_subentry(agent.entry, agent.subentry, data=data)
