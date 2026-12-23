"""The setup flow's decisions, free of Home Assistant imports so the tests can drive them with plain
data: what installing the Card Designs add-on still needs, and an agent's AI tools with Terrazzo's
turned on or off.
"""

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
