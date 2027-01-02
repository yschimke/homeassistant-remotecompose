# A dashboard as a live web page

`panel.py` serves a Home Assistant dashboard as a web page, for a phone or tablet used as a desk
panel. It was made for [PhoneBox](https://github.com/ersinkoc/phonebox), which turns an old Android
phone into a panel for your computer, and works in any browser.

It runs on the computer and needs Python 3.9 or later and `terrazzo.py` beside it.

## Try it

```sh
python3 terminal-client/panel.py
```

That is the public demo home: you can look but not change anything. It prints an address such as
`http://192.168.1.10:8770/<key>/`. Open it in a browser.

Your own home needs what the [terminal client](README.md#your-own-home) needs:

```sh
export HA_URL=https://homeassistant.example
export HA_TOKEN=…            # your profile > Security > Long-lived access tokens
python3 terminal-client/panel.py --list
python3 terminal-client/panel.py wall-panel
```

## In PhoneBox

Add a **Custom HTML** widget to a page, put the address in **Web page address**, and save. It needs
Android 7 or later, and a phone that reaches the computer over the network: USB alone isn't enough.

One server does for several widgets. Each address can pick what it shows:

| | |
|---|---|
| `?dashboard=wall-panel` | Another dashboard. |
| `?view=2` | That view of it, from 1. |
| `?page=3` | That page alone, from 1, without the page buttons. |
| `?light=1` | Light cards. |

## Using it

A view is packed into pages the size of the widget. ▲ and ▼, a swipe up or down, or the wheel change
page. A tap runs the card's own action, as on a wall panel, after the card's own question if it has
one. Details and links to other dashboards open in place, with a back button, and close by
themselves after two minutes.

## Who can use it

- Home Assistant's token stays on the computer. The page never has it.
- The key in the address is the only lock: **anyone with the address can see and tap the dashboard**
  as the token's user. A Home Assistant user of its own, without administrator rights, keeps that
  small, and `--read-only` makes taps do nothing.
- It is plain `http`, so a device that can watch your network's traffic can read the address. Don't
  forward the port to the internet.
- The key is made once and kept in `~/.config/terrazzo/panel-key`. Delete that file for a new one, or
  set `TERRAZZO_PANEL_KEY`. `--listen 127.0.0.1` keeps the page to this computer.

It fetches the web player from ha.coo.ee as it starts (`--player FILE` uses one of yours). The
phone fetches the cards' typefaces from Google Fonts, and uses its own without.

## Limits

- Camera pictures are stills, fetched once a minute.
- A card without a design is left out, as on a wall panel.

## Tests

```sh
python3 terminal-client/test/panel_test.py
```

They run the server against a stand-in Home Assistant. They don't run the page's script in a browser.
