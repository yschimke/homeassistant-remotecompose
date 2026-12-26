---
title: Change a dashboard by describing it
---

# Change a dashboard by describing it

Say "Put the heating first, then the lights." An agent drafts the change, and you see it drawn with
your own cards and current values before you keep it.

![Two waiting drafts, and one open with Ask for changes and Apply](../images/dashboard-drafts.png)

You need [the integration](../HOME_ASSISTANT.md) and an agent. Applying a change needs a Home
Assistant administrator.

## With the agent in Home Assistant

1. Open the dashboard. On Android, choose **Edit with** your agent's name in the **⋮** menu. On a
   computer or in the browser, open the chat in the corner.
2. Say what you want.
3. Look at the draft. Choose **Ask for changes** to say what is wrong with it.
4. Choose **Apply** to keep it. **Undo** puts the dashboard back.

Until you apply it, your dashboard stays as it is.

Some things to ask for:

- "Group the lights in this view into a compact section. Leave the other cards alone."
- "Put what I check every morning at the top: weather, heating, front door."
- "Make a new dashboard for the garden."

## With Claude Code, Claude, ChatGPT or another AI app

[Connect the app](../HOME_ASSISTANT.md#claude-chatgpt-claude-code-or-another-ai-app) once, then ask it
there. For example: *"Look at my Home dashboard in Home Assistant and draft a tidier version."*

Its draft waits for you in Terrazzo. Open it from the drafts button, and apply it or ask for changes
as above.

You can also tell the app to apply a draft for you, if its Home Assistant user is an administrator.
The user that Terrazzo makes for it isn't one, so it can only draft.

## By hand

You don't need an agent for a small change. Choose **Edit dashboard** in the **⋮** menu to move,
change or remove cards yourself.

## If a dashboard can't be changed

Home Assistant can't save changes to its automatic Overview, or to a dashboard kept in YAML. Choose
**Take control** in Home Assistant for the first.
