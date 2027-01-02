# Player extensions for card updates

rc-players has experimental extensions that let a document read data its host changes, instead of
being encoded again. This is what they do for our cards, measured with rc-players 5.1.0 on
2027-01-02. No shipped card uses them: the cards are in `ExtensionCards.kt`, on test classpaths only.

## What to use

| Card | Use | Why |
| --- | --- | --- |
| One value (tile, entity, gauge) | [named bindings](live-card-updates.md), as now | Already the fastest, and every player has them |
| A list (to-do, calendar, media queue) shown in the app | re-encode, as now | Structured data saves little: the player lays the rows out again either way |
| A list sent to a player somewhere else | structured data, once it is stable | About 130 bytes an update, where a new document is 7 to 35 KB |
| History graph | time series, once it has a plain form | The clear gain: one reading is appended, not the whole day |
| Launcher widget | re-encode, as now | See [Players without the extension](#players-without-the-extension) |

## Measurements

Desktop JVM, medians of one run, from the change to the finished frame. "Today" is capture (off the
main thread in the app) plus player. These are for comparing columns, not for a phone.

| Change | Today | Extension | Extension written out as a plain document |
| --- | --- | --- | --- |
| To-do, 5 items, one added | 5.9 + 16.6 ms, 7,147 B | 12.4 ms, 129 B | 22.3 ms |
| To-do, 5 items, one renamed | 3.4 + 9.9 ms, 6,407 B | 16.4 ms, 127 B | 17.9 ms |
| To-do, 30 items, one added | 5.1 + 39.2 ms, 25,807 B | 32.1 ms, 129 B | 53.8 ms |
| To-do, 30 items, one renamed | 5.5 + 37.9 ms, 25,067 B | 33.0 ms, 127 B | 39.9 ms |
| History, 288 readings, one more | 2.7 + 4.5 ms, 8,091 B | 0.6 ms | none published |
| One value | 0.9 ms (named binding) | 1.4 ms | not tried |

The trial to-do card has no "Active" and "Completed" captions, so its sizes are a little low. The
document that reads the data is 2,515 B for a list of any length. Over the stream protocol, which
already sends only what changed, a rename in 30 items is 267 B today and 151 B with the extension;
ticking an item is 2,948 B and 208 B.

To measure again:

```
TERRAZZO_MEASURE_EXTENSIONS=/tmp/measure.txt ./gradlew :app-ui:jvmTest --tests '*CardExtensionsMeasureTest*' --rerun
```

## Switching it on by negotiation

The stream protocol has this already. A player lists its extensions and their versions before its
`Hello`. `rcDocumentHost` sends the extension's operations to a player whose version is at least its
own, and to any other the same card with the data written out as a plain document. The card is
written once and doesn't know which was sent. A request with no connection to keep says the same in
the call: `host.next(held, extensions = mapOf(id to version))`.

`CardExtensionsTest` checks this: no version, an older, the same and a newer one; both kinds of
player on one host at once; items added, renamed, ticked and removed; and that a tap in either names
the item by its `uid`, also after the rows moved.

Negotiation must not be skipped. Sent the extension's document, the web player draws an empty card
and reports no error, and a launcher refuses it.

What a host has to do itself:

- **Split and format.** A document can't compare texts or filter a list, so the host sends active and
  done items as two lists.
- **Choose per card for time series.** `RcTimeSeriesFeeds` writes no plain form, and the modules that
  would are not published. A player without it has to be given the converter's document.
- **Give the card a fixed size.** A player whose card is as tall as its rows reports each new height,
  the host makes another version for it, and a tap at that moment can be lost: 37 of 600 taps on a
  loaded machine, with and without the extension, and none of 600 when the size wasn't reported. Why
  the player drops the tap isn't confirmed.

## Players without the extension

Only the Compose player has the extensions. The plain form, tried once by hand with the to-do card:

| Player | Draws | Taps |
| --- | --- | --- |
| Compose, without the extension | yes | name the item |
| Web (TypeScript) | yes | `do toggle_item`, with `todo.active[uid=milk]`; `ha-card.js` would have to read that |
| Launcher, Android 16 and 17 | no | no |
| Rust (wall panel), Swift, AndroidX | not tried | not tried |

A launcher refuses the plain form because its player keeps 1,000 values, and both the host and the
flattener give ids far above that (`1048574`). With only the text ids made small by hand, Android 16
drew the card correctly. Its taps still did nothing: `RemoteViews` runs actions by number, and these
have names. Both would be generic steps in rc-players' `edit` module, not changes to a card.
