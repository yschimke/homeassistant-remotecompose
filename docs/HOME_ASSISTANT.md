# Add Terrazzo to Home Assistant

The Terrazzo app shows your dashboards without this. Add the integration for:

- **agents**: ask your home a question, or change a dashboard by describing it;
- **notifications** on your phone while the app is closed, and widgets that follow changes sooner;
- **your browser**: Terrazzo's card designs on your own dashboards, and full-screen wall panels.

You need Home Assistant 2026.11 or newer and an administrator account. It works on Home Assistant
OS, Container and Core.

## 1. Install

[Open Terrazzo in your Marketplace](https://my.home-assistant.io/redirect/marketplace_repository/?owner=yschimke&repository=homeassistant-remotecompose&category=integration)
and choose **Install**. The first time, Home Assistant asks you to connect a GitHub account.

If the link doesn't open, go to **Settings → Marketplace → ⋮ → Add from link** and enter
`https://github.com/yschimke/homeassistant-remotecompose`.

## 2. Add it

Setup opens by itself. Press **Submit**. There is nothing to choose.

## 3. Open it

Open the Terrazzo app on your phone or computer, or go to `/terrazzo` on your Home Assistant.

If you have no dashboard of your own yet, choose a ready-made one, such as Lights or Climate. It is
filled in with your own devices. Look it over, then choose **Add to Home Assistant**.

That's all you need. The rest of this page is optional.

<a id="dashboard-editing-setup"></a>

## Add an agent

An agent can answer questions about your home and draft changes to your dashboards. Use one that
lives in Home Assistant, an AI app you already have, or both.

### An agent in Home Assistant

This is the one you talk to inside Terrazzo.

1. If you have no AI in Home Assistant yet, go to **Settings → Devices & services → Add
   integration** and add Anthropic (Claude), OpenAI, Google Gemini or Ollama. Most need a key from
   the provider, who may charge for use. Ollama runs a model on your own computer.
   With Claude, keep the model Home Assistant starts you on, Claude Haiku 5.5.
2. Open **Terrazzo** in **Settings → Devices & services**, and choose **Reconfigure → Let Home
   Assistant's AI agents edit dashboards**.
3. Tick your agent, and choose it as the agent for Terrazzo's chat.
4. Leave **Allow longer answers** on, if you see it. Without it, a long dashboard draft can be cut off.
   A longer answer costs a little more.
5. If you like, turn on **Pass the chat's harder requests to a bigger model**. Your agent keeps the
   everyday requests, and only the hard ones cost more.

On an Android phone, **Home chat** walks you through the same steps.

To let the agent switch things as well, turn on **Assist** in the agent's own settings.

**Agents that may also use history, automations and logs** is off, and best left off for an agent the
household shares. It is for an agent that only you, an administrator, use. With it on, the agent:

- can see and control every device, locks and alarms included, and change settings;
- stops answering anyone who isn't an administrator, and voice speakers.

![The chat over a demo dashboard: suggested questions, then a reply with live cards](images/ask-your-home.png)

### Claude, ChatGPT, Claude Code or another AI app

1. Open **Terrazzo** in **Settings → Devices & services**, and choose **Reconfigure → Connect Claude,
   ChatGPT or another AI app**.
2. Say how the app connects:
   - **It signs in**, for Claude, ChatGPT and other apps. Your Home Assistant needs a public `https`
     address for this.
   - **It takes a command or a token**, for Claude Code, Codex and other tools on your
     computer.
3. Choose what it may do. With **drafts only**, it can read your home and suggest changes, and you
   apply them yourself.
4. Copy what the last screen shows into the app. The password or token isn't shown again.

Through Terrazzo, the app keeps to what you chose, and can never switch locks or alarms.

**Only give these details to an app you trust.** They belong to a new Home Assistant user. It isn't
an administrator, but anyone who has its password or token can use it outside Terrazzo, and there it
can control your devices, locks and alarms included. To cut an app off, delete its user under
**Settings → People → Users**.

### Try it

Open a dashboard and ask: *"Group the lights in this view into a compact section. Leave the other
cards alone."* You see the draft drawn with your own cards. **Apply** keeps it, and **Undo** puts the
dashboard back.

<a id="add-a-remote-compose-lovelace-card"></a>

## Use Terrazzo's cards in your browser

Edit a dashboard in Home Assistant, choose **Add card**, and pick **Remote Compose**. Choose the
entity and a style.

If the card isn't listed, your dashboard resources are kept in YAML:
[add the card yourself](home-assistant-reference.md#add-a-remote-compose-lovelace-card).

## Save a picture when a camera sees someone

Home Assistant's snapshot action gives a black picture for cameras that only stream live video, such
as Google's Nest. Terrazzo's **Save a camera picture** action works for those too. It connects for a
few seconds, saves one picture and disconnects.

```yaml
triggers:
  - trigger: state
    entity_id: event.back_door_motion
    not_from: unavailable
conditions:
  - "{{ trigger.to_state.attributes.event_type == 'camera_person' }}"
actions:
  - action: terrazzo.save_camera_picture
    data:
      entity_id: camera.back_door
      filename: /media/security/last_person_back_door.jpg
```

To show it on a dashboard, add the **Local file** integration with the same file, and put its camera
in a picture card. [How it works and its limits](architecture/camera-pictures.md).

## Set up a wall panel

Open this address on the tablet, with your dashboard's name in place of `wall-panel`:

```
https://YOUR-HA/terrazzo?dashboard=wall-panel&wall
```

It goes full screen at the first tap, keeps the screen awake, goes back to the first page after use,
and shows a clock when nobody is using it. Each of these can be
[changed or turned off](home-assistant-reference.md#wall-panels).

### Show something on an ESP32 wall panel

An [ESP32 panel](../wall-panel-rs/README.md) that runs Terrazzo is a device under **Settings → Devices &
services → Terrazzo** once it has started. You can rename it there, choose its dashboard, card style and
navigation bar, and see which view it shows and whether it is connected. An automation can use all of
these.

**Terrazzo: Show on a wall panel** shows a dashboard, one of its views, or one entity's details. With a
time, the panel goes back to what it showed once nobody has touched it for that long:

```yaml
alias: Show who rings the doorbell
triggers:
  - trigger: state
    entity_id: event.front_door_doorbell
actions:
  - action: terrazzo.show_on_wall_panel
    data:
      device_id: YOUR-PANEL   # picked from a list in the editor
      dashboard: wall-panel
      view: front-door
      duration: "00:00:30"
```

The panel's own user has to be allowed to see the dashboard.

## Update

New releases appear under **Settings → Updates**. Install one, restart Home Assistant, then reload
any open Terrazzo pages. If a card still looks old, reload once more.

## If something is wrong

| What you see | What to do |
| --- | --- |
| No chat button in the app | Choose an agent for Terrazzo's chat, as [above](#an-agent-in-home-assistant) |
| The chat says it can't read dashboards | Open **Settings → Repairs**, which links to the setting to turn on |
| **It signs in** says there is no public address | Set one up under **Settings → System → Network**, or with Home Assistant Cloud |
| An AI app won't connect | Choose **Reconfigure** again for new details |
| A dashboard isn't offered at `/terrazzo` | Home Assistant's built-in pages, such as Energy, can't be shown there. Dashboards you made can |

For anything else, [report it](https://github.com/yschimke/homeassistant-remotecompose/issues).

## More detail

YAML, installing by hand, going back to an older version, permissions, and what an agent is sent are
in [the reference](home-assistant-reference.md).
