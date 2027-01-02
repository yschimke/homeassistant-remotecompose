# The panel, simulated

Runs the firmware for the [7" ESP32-S3 board](../boards/esp32s3-touch-lcd-7) on a computer, unchanged:
the chip's own ROM, the bootloader, both cores, and what is on the flash. It takes as long as it does
on the board, has the board's memory and no more, and shows its screen.

It is [Espressif's QEMU](https://github.com/espressif/qemu) with [`qemu.patch`](qemu.patch) on top.

```sh
./build.sh                       # once: some minutes. It says at its top what it needs.
./sim.py path/to/wall-panel      # an ELF file, with espflash installed, or an image of the flash
```

A window has the screen, where the mouse is a finger. The firmware's log comes out in the terminal.

For a script or an agent, without a window:

```sh
./sim.py wall-panel --do "until start:; wait 3; shot home.png; swipe 600 240 200 240; wait 1; shot next.png; pace"
```

`./sim.py --help` has all the steps. `--fast` doesn't wait for the clock, where the computer is quicker
than the board: the firmware still measures the board's times.

## How long drawing takes

`bench.py` times typical cases, one after the other: all of a screen, one reading or light that changes,
turning to a screen, a slider under a finger, and documents that move in each frame, one of them a line of
type whose weight changes. It takes the firmware with `bench-at-start`, which draws them by itself, and a
home from [`terrazzo-wall-cases`](../crates/terrazzo-wall-cases):

```sh
SAMPLE_HOME=$PWD/../../crates/terrazzo-wall-cases/homes/1x cargo build --release --features bench-at-start   # in the board's folder
./bench.py wall-panel.elf --save before.json
./bench.py wall-panel.elf --against before.json     # after a change: what is faster, and a * where pixels differ
```

The home in `homes/1.5x` is for a build at a scale of 1.5. `BENCH_ONLY=spinner` at build time keeps to the
cases that begin so, for a trace of one.

## What annoys on the screen

`--glitches` lists at the end what shouldn't have been on the screen, and the exit code is then 1. The step
`glitches` lists it so far. There are two places to look:

- **The glass**, with any firmware. The simulator compares each refresh, 39 a second, with the one before and
  the one after. Rows that were elsewhere for only one of them slipped on their way from memory to the
  display, where no picture of the firmware's own shows it. A slip that stays for longer isn't found, nor one
  that is there in every refresh, such as from firmware that stalls in each: nothing shows where the rows
  belong.
  `--pictures FOLDER` saves the glass before and during each.
- **The pictures that the firmware draws**, if it is built with the feature `glitches`. It logs a line that
  begins with `glitch:` for each, on a real panel too.

```sh
cargo build --release --features glitches   # in the board's folder
./sim.py wall-panel.elf --glitches --do "until start:; wait 8; swipe 600 240 200 240; wait 8"
```

| The firmware says | When |
|---|---|
| moved 40 px down | Rows are higher or lower than before, on a page that nobody turned. If they went back at once, it says after how long. |
| flickered | Something changed and was as before within 0.7 s |
| blank | A part of the screen was empty for up to 0.7 s, then had something again |
| 25% came 1200 ms after the rest of the page | At least 3% of a page changed within 3 s of its first picture, such as a photo |
| a touch showed after 900 ms | The first change or mark after a finger went up took more than 0.4 s |
| a finger waited | It came down or went up while the panel did one thing for more than 0.4 s |
| the glass showed rows out of step | The display's driver noticed that rows slipped, and put them right |

The firmware knows pixels and touches, not the design. So it takes more than three changes in a row for an animation,
and says nothing of what is in it, or beside it at the time. It doesn't see what moves sideways, what jumps
within a second of a touch, or what is wrong all the time, such as letters that are cut off.

A touch is answered once what it is on is marked, which is at once mostly. How long the new value takes
after that isn't said.

After a touch that does nothing, a value that changes by itself within 3 s counts as its answer, and as a
late one. The thermostat of the made-up home is like that: its − and + do nothing, and its temperature
changes every 13 s.

Each new picture is read whole from PSRAM for this, which holds up what comes next. The log says how long
that takes, 25 to 32 ms. So measure speed without it, and don't leave it on a wall. It may make rows slip
too, so look for those on the glass with firmware that doesn't have the feature.

The [desktop panel](../README.md#trying-it) has `--glitches` too, and saves pictures of each. Time there
doesn't pass while it draws, so nothing is slow.

## What a frame needs of the code cache

The firmware runs from flash through a cache of 32 KB. Code that doesn't fit is read again, each frame:

```sh
./sim.py wall-panel.elf --trace frame.trace --do "until bench: end"
./code.py frame.trace wall-panel.elf --stretch -1
```

The trace has each line of the caches that is used while the firmware has the processor's performance
counters on, as the panel's bench has around a frame. `code.py` says how much code that is, which functions
wait for theirs, and what a larger cache or some functions in internal memory would save. A trace takes
4 bytes for each, so some tens of MB a frame.

## Other boards

`--device` is a file like [`devices/esp32s3-touch-lcd-7.json`](devices/esp32s3-touch-lcd-7.json): the size
of the screen for the touch controller, the flash, the PSRAM, and under `timing` whatever differs from the
patch. The firmware itself sets the clocks, the form of the caches and the screen, and the simulator
follows. It has to be an ESP32-S3 with a parallel RGB screen. `--set` changes one thing for a run, also to
what no chip has:

```sh
./sim.py wall-panel --set code_cache_kb=64      # would a larger cache help?
./sim.py wall-panel --set psram_byte_x16=48     # PSRAM on four lines
./sim.py wall-panel --set erase_us=400000       # flash that takes that long to erase a sector, not 45 ms
./sim.py wall-panel --set picture_late_us=350   # the picture's rows leave 0.35 ms later than on paper
./sim.py wall-panel --set picture_late_us=-350  # or sooner
```

The last is for a display driver that reckons where the screen is from the time. A real panel's picture
doesn't start at quite the moment that the registers give, and a driver that is right only on paper moves
pictures there that were fine. Rows move, counted from the write that starts the screen and from the VSYNC
interrupt alike, and the DMA's interrupts move with them. Try a few on both sides. By how much a real
panel differs isn't known. Sooner goes as far as the blank lines above a picture, and it warns beyond that.
Stay within about 350: at 700, a driver that doesn't reckon from the time slips too. What to look for is not
only a plain run that slips, but also a real stall that is no longer put right.

## Would another chip be faster?

`estimate.py` guesses how long the same screens take on other boards, to choose hardware by:

```sh
./estimate.py wall-panel.elf --save runs     # the firmware of bench.py, some minutes
./estimate.py --runs runs                    # again, after a change to chips.json
```

It is a rough guide and nothing more. The firmware stays the ESP32-S3's. The simulator runs it with the
memory and caches of the other chip, and the script then scales what isn't waiting by the processor's clock and
CoreMark, and what draws by the number of pixels. What graphics hardware could save is a guess, and the player
uses none yet: the column `memory and CPU` is without it. [`chips.json`](chips.json) has all the numbers.

Mean times in ms, best case to worst, with the firmware of 2027-01-02 at a scale of 1:

| Board | Graphics hardware | Whole screen | Without it | One reading |
|---|---|---:|---:|---:|
| Yours: Waveshare 7", ESP32-S3 | none | 144 | 144 | 32 |
| VIEWE 4.3", ESP32-S31 | 2d | 25-57 | 38-64 | 7-13 |
| Waveshare 4" wall box, ESP32-P4 | 2d | 25-69 | 38-77 | 6-14 |
| Waveshare 7B, ESP32-P4 | 2d | 29-81 | 45-91 | 7-15 |
| Waveshare 8" or 10.1" cased, ESP32-P4 | 2d | 46-132 | 73-149 | 9-21 |
| ST STM32U5G9J-DK2, 5" | 2.5d-vector | 15-31 | 52 | 8-10 |
| ST STM32H7S78-DK, 5" | 2.5d | 9-28 | 21-45 | 3-7 |
| ST STM32N6570-DK, 5" | 2.5d | 6-13 | 13-20 | 2-4 |
| Raspberry Pi 4 and Touch Display 2, 7" | none | 17-22 | 17-22 | 3 |
| Round 1.75" AMOLED, ESP32-S3 | none | 101 | 101 | 27 |
| Round 1.75" AMOLED knob, ESP32-P4 | 2d | 12-31 | 17-34 | 5-9 |
| Round 3.4", ESP32-P4 | 2d | 30-84 | 46-95 | 7-15 |
| Square 2.16" AMOLED, LilyGO T-Display SF32 | 2.5d | 32-42 | 55 | 12-14 |
| Round 1.4" AMOLED, Ambiq Apollo510 kit | 2.5d-vector | 7-12 | 19 | 4-5 |

What speaks for and against them:

- An ESP32-P4 that fills 768 KB of PSRAM by itself [took 11.4 ms](https://github.com/esp-rs/esp-hal/pull/7152).
  Here the same clearing takes 8 to 19 ms on it, so the truth is between the two ends.
- In LVGL's benchmark at 800x480, an ESP32-P4 is said to be at least 2.4 times as fast as an ESP32-S3. Here it is
  2.5 to 5 times, so expect the slower end.
- The display's rows are still copied by a core here, which an ESP32-P4's screen wouldn't need.
- A round AMOLED gets its picture over four wires, about 11 ms for all of it, which isn't counted.

## What is the same as on the board

| | |
|---|---|
| Processor | Two LX7 cores at the speed that the firmware sets, 240 MHz here. What an instruction takes depends on those before it: loads that are used at once, branches, division, floating point. The performance counters count. |
| Memory | 512 KB inside, at its two addresses, less what the caches take. 8 MB of PSRAM, 8 MB of flash. An access outside them is the same exception. |
| Caches | Their size, ways and lines as the firmware sets them, shared by both cores. The data cache fetches a range ahead when it is told to, and `pace` counts those lines. |
| PSRAM and flash | One bus, at their widths and clocks. Misses, write-backs and both cores wait for each other on it. |
| Screen | 800x480 from `LCD_CAM` and its DMA, a line at a time at the panel's pixel clock. A refill that comes late shows as it does on the glass. |
| Touch | The GT911 with up to 5 fingers, and the CH422G that resets it and turns the light on, over I2C at its speed. |
| Rest | Timers, USB serial, watchdogs, flash writes, and the ROM's functions, from Espressif. |
| Erasing and writing flash | It takes time, and `pace` says if a core reads from flash meanwhile, which goes wrong on a chip. Code that is in the cache counts only with `--trace`. |

## What isn't

- **There is no radio**, so no Wi-Fi or Bluetooth. Build without `WIFI_TEST_SSID` and the panel shows its
  made-up home. `--net` adds an Ethernet port, which the firmware has no driver for yet.
- **Without a network the firmware never lets drawing use internal memory**, so frames take longer than
  on a panel that is online. That is the firmware's, and a panel without Wi-Fi does the same.
- **Times are a model**, [within about 5% of a panel](#how-close-it-is) for a whole screen, and further off
  for parts of one. It is no substitute for a last look at one.
- What the DMA reads from PSRAM is always what the processor wrote last. On a chip, a forgotten write-back
  of the cache shows old data.
- How the data cache shares the bus with the cores while it fetches ahead is a guess: it asks for its next
  line at once. `--set preload_rest=300` leaves the bus free for that many cycles between two. What a
  chip does when it is told to while it is still at the last range isn't known: here, the new one replaces it.
- The SD card slot, CAN and RS485 have nothing on them, and pins don't raise interrupts.

## How close it is

The panel's own bench on one screen, gauges and a thermostat, in milliseconds:

| | Panel | Simulated | |
|---|---:|---:|---:|
| **All of a screen** | **360** | **352** | **-2%** |
| Working out the layout | 91 | 78 | -14% |
| What isn't in a part of the bench | 69 | 71 | +3% |
| One number changes | 94 | 92 | -2% |
| Waits for data, in millions of cycles | 7.3 | 7.3 | 0% |
| Waits for code, and slow divisions | 17.7 | 15.4 | -13% |

So it is a little fast, most of all where a lot of code runs once. It also starts 0.2 to 0.3 s sooner.
This is with the code cache giving up the line that came first. Any line is as close, and the one that
wasn't used for the longest is further off: 336 ms, and 13.0 million cycles of waits for code.
The panel had Wi-Fi on, and its figures are from a few builds of the firmware, which may be some of it.
This is one screen: others can be further off.

The glass gets 39 frames a second on both. On a four-core computer it keeps up with the clock, within a
fifth of a second.

## Trying it without the player

The firmware needs the player's repository, which isn't public. [`check`](check) doesn't: two small
programs for the same board, with the [`esp` toolchain](../README.md#building-the-firmware).

```sh
cd check && cargo build --release
../sim.py target/xtensa-esp32s3-none-elf/release/screen     # draws, and a square where it is touched
../sim.py target/xtensa-esp32s3-none-elf/release/timing     # how long instructions and memory take
```

`timing` also says which line the code cache gives up for another. The simulator takes the one that came
first, as that [fits a panel's bench](#how-close-it-is), but it is a guess: Espressif doesn't say.
`--set code_policy=0` is the one that wasn't used for the longest, and `2` any. A run of `timing` on a board tells them apart, by its lines with `code cache`.

They run on a board too, with `espflash flash --monitor`, to compare what they log. There `screen` shows
nothing, since it doesn't connect the chip's pins to the glass.

## Changing it

The patch is against the revision in `build.sh`, which leaves the source in `build/qemu`:

```sh
cd build/qemu && ninja -C build qemu-system-xtensa
git add --intent-to-add . && git diff > ../../qemu.patch
```

The numbers are at the top of `target/xtensa/timing.c`. `--set psram_read_over=60`
tries others without building.

`qemu.patch` is under QEMU's license, the GPL, version 2 or later. The rest is under this repository's.
Nothing of QEMU is in the firmware.
