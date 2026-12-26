"""Connects an AI app outside Home Assistant (Claude, ChatGPT, Claude Code, …) from the setup flow.

The MCP server acts as one Home Assistant user (`CONF_MCP_USER`). Rather than leave the person to make
one under Settings → People, this makes a user of Terrazzo's own, not an administrator, and hands back
what the app asks for: a username and password to sign in with, or a token for a command line tool.
"""
import secrets
from datetime import timedelta

from homeassistant.auth.const import GROUP_ID_USER
from homeassistant.auth.models import TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN
from homeassistant.auth.providers import homeassistant as password_provider
from homeassistant.helpers.network import NoURLAvailableError, get_url

from .const import MCP_URL

USER_NAME = "Terrazzo assistant"
USERNAME = "terrazzo-assistant"
TOKEN_NAME = "Terrazzo command line"
# As long as a token made on a Home Assistant profile page lasts.
TOKEN_LIFETIME = timedelta(days=3650)


async def async_find(hass, user_id):
    """The user made here earlier, from its id (`DATA_APP_USER`); None if it was deleted, switched
    off or made an administrator since, in which case it is no longer this module's to hand out."""
    user = await hass.auth.async_get_user(user_id) if user_id else None
    return user if user is not None and user.is_active and not user.is_admin else None


async def async_ensure_user(hass, user_id):
    """The user the app acts as: the one made earlier, or a new one that isn't an administrator."""
    if user := await async_find(hass, user_id):
        return user
    return await hass.auth.async_create_user(USER_NAME, group_ids=[GROUP_ID_USER])


async def async_sign_in(hass, user):
    """A username and new password for `user`. The password is kept nowhere but in Home Assistant's
    own (hashed) store, so asking again replaces it; an app already signed in stays signed in."""
    provider = password_provider.async_get_provider(hass)
    password = secrets.token_urlsafe(12)
    if username := provider.async_get_username(user):
        await provider.async_change_password(username, password)
        return username, password
    username = USERNAME
    while True:
        try:
            await provider.async_add_auth(username, password)
            break
        except password_provider.InvalidUsername:  # Taken, by a user this module didn't make.
            username = f"{USERNAME}-{secrets.token_hex(2)}"
    credentials = await provider.async_get_or_create_credentials({"username": username})
    await hass.auth.async_link_user(user, credentials)
    return username, password


async def async_token(hass, user):
    """A new long-lived token for `user`, in place of the one made here before."""
    for token in list(user.refresh_tokens.values()):
        if token.token_type == TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN and token.client_name == TOKEN_NAME:
            hass.auth.async_remove_refresh_token(token)
    refresh = await hass.auth.async_create_refresh_token(
        user,
        client_name=TOKEN_NAME,
        token_type=TOKEN_TYPE_LONG_LIVED_ACCESS_TOKEN,
        access_token_expiration=TOKEN_LIFETIME,
    )
    return hass.auth.async_create_access_token(refresh)


def public_url(hass):
    """The MCP server's address on the internet, which an app that connects from its maker's servers
    needs; None for a home that has none."""
    try:
        base = get_url(hass, allow_internal=False, allow_ip=False, require_ssl=True, prefer_cloud=True)
    except NoURLAvailableError:
        return None
    return f"{base}{MCP_URL}"


def nearest_url(hass):
    """The address for a tool on the person's own computer: the public one, else the home's."""
    if url := public_url(hass):
        return url
    try:
        return f"{get_url(hass, prefer_external=False)}{MCP_URL}"
    except NoURLAvailableError:
        return f"http://homeassistant.local:8123{MCP_URL}"
