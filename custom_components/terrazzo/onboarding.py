"""The setup flow's decisions, free of Home Assistant imports so the tests can drive them with plain
data: what installing the Card Designs add-on still needs, and an agent's AI tools with Terrazzo's
turned on or off.
"""
import re

# The add-on repository the Supervisor needs before it can install the Card Designs add-on: this
# repository's `repository.yaml` lists `design-server/addon`.
ADDON_REPOSITORY = "https://github.com/yschimke/homeassistant-remotecompose"


def _same_repository(a, b):
    def norm(url):
        url = str(url or "").strip().lower().rstrip("/")
        return url[:-4] if url.endswith(".git") else url

    return norm(a) == norm(b)


def needs_repository(repositories):
    """Whether the Supervisor's `GET /store/repositories` list lacks the add-on repository."""
    return not any(
        _same_repository(repo.get("source") or repo.get("url"), ADDON_REPOSITORY)
        for repo in repositories or ()
        if isinstance(repo, dict)
    )


def install_steps(addon):
    """What the Card Designs add-on still needs, in order, from the store's entry for it (`GET
    /store/addons`, with `installed` and, once installed, `state`): some of "install" and "start".
    An add-on the store doesn't list yet needs both."""
    if not addon or not addon.get("installed"):
        return ["install", "start"]
    if addon.get("state") != "started":
        return ["start"]
    return []


def api_list(apis):
    """An agent's `llm_hass_api` (a list of ids, one id, or absent) as a list of ids."""
    if apis is None:
        return []
    if isinstance(apis, str):
        return [apis]
    if isinstance(apis, (list, tuple)):
        return [api for api in apis if isinstance(api, str)]
    return []


def has_api(apis, api_id):
    """Whether an agent's `llm_hass_api` (a list of ids, one id, or absent) has [api_id] on."""
    return api_id in api_list(apis)


def apis_with(apis, api_id, on):
    """An agent's `llm_hass_api` (a list of ids, one id, or absent) with [api_id] turned [on], the
    others kept in their order. Returns a list; an agent without any API gets `[api_id]`."""
    kept = [api for api in api_list(apis) if api != api_id]
    return kept + [api_id] if on else kept


def chosen_apis(apis, control, *, dashboards_api, control_api, control_apis):
    """The AI tools to turn on for an agent chosen from the apps' guided setup: the dashboard tools
    always (the chat's cards come from them), and [control_api] when the person asked for device
    control and the agent has none of [control_apis] yet. Nothing is ever turned off: the agent may
    answer elsewhere too."""
    changes = {dashboards_api: True}
    if control and not any(has_api(apis, api) for api in control_apis):
        changes[control_api] = True
    return changes


# How long a reply an agent may write, in tokens. The integrations below start at 3000, which cuts a
# whole dashboard draft short; a reply costs what it writes, not its limit.
REPLY_LIMIT = "max_tokens"
LONG_REPLY = 16_000
# The integrations that keep the limit as `max_tokens` beside `recommended`, and read either way.
LIMITED_INTEGRATIONS = ("anthropic", "openai_conversation", "google_generative_ai_conversation")
# Models that can't write [LONG_REPLY]: their service refuses the request.
SHORT_MODELS = re.compile(r"(models/)?(gpt-3\.5|gpt-4$|gpt-4-|claude-3-|gemini-1|gemini-2\.0)")


def short_answers(integration, options):
    """Whether an agent's replies are held below [LONG_REPLY] and [longer_answers] can raise that."""
    if integration not in LIMITED_INTEGRATIONS or SHORT_MODELS.match(str(options.get("chat_model") or "")):
        return False
    limit = options.get(REPLY_LIMIT)
    return not isinstance(limit, (int, float)) or limit < LONG_REPLY


def longer_answers(options):
    """An agent's [options] with replies up to [LONG_REPLY]. Its integration's own form drops the
    limit again while `recommended` is on, so that goes off; what the agent doesn't set itself, its
    model included, still follows the integration."""
    return {**options, "recommended": False, REPLY_LIMIT: LONG_REPLY}


# Each AI integration's bigger model for the requests a small one finds hard: its id and its name.
# Claude Opus is the one the evals ran (evals/home-agents); the others are their makers' counterparts.
STRONGER_MODELS = {
    "anthropic": ("claude-opus-5-6", "Claude Opus 5.6"),
    "openai_conversation": ("gpt-6.1-sol", "GPT-6.1 Sol"),
    "google_generative_ai_conversation": ("models/gemini-3.8-flash", "Gemini 3.8 Flash"),
}
# The small models, which each integration also starts with when the agent names none.
SMALL_MODELS = re.compile(r"haiku|luna|-mini|nano|flash-lite|gpt-3|gpt-4|gemini-[12]\b")
CHAT_MODEL = "chat_model"


def stronger_model(integration, options):
    """The bigger model of an agent's [integration] as `(id, name)`, while its [options] have it on a
    small one; else None: it is big already, or runs on the person's own computer (Ollama), or its
    service sells everyone's models (OpenRouter), so the choice is theirs."""
    model = options.get(CHAT_MODEL)
    return STRONGER_MODELS.get(integration) if not model or SMALL_MODELS.search(str(model)) else None


def stronger_options(integration, options):
    """An agent's [options] as its stronger twin has them: the bigger model, longer replies, and the
    same instructions and tools."""
    return {**longer_answers(options), CHAT_MODEL: STRONGER_MODELS[integration][0]}


def _version(text):
    """`0.1.111` as (0, 1, 111); None for anything else (`dev`, a hash)."""
    parts = str(text or "").strip().lstrip("v").split(".")
    if not parts or not all(part.isdigit() for part in parts):
        return None
    return tuple(int(part) for part in parts)


def older(installed, wanted):
    """Whether the add-on's [installed] version is older than [wanted], the integration's own: they
    are released together with the same version. False when either isn't a plain version."""
    have, want = _version(installed), _version(wanted)
    return have is not None and want is not None and have < want
