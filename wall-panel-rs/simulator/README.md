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

## What is the same as on the board

| | |
|---|---|
| Processor | Two LX7 cores at the speed that the firmware sets, 240 MHz here. What an instruction takes depends on those before it: loads that are used at once, branches, division, floating point. The performance counters count. |
| Memory | 512 KB inside, at its two addresses, less what the caches take. 8 MB of PSRAM, 8 MB of flash. An access outside them is the same exception. |
| Caches | Their size, ways and lines as the firmware sets them, shared by both cores. |
| PSRAM and flash | One bus, at their widths and clocks. Misses, write-backs and both cores wait for each other on it. |
| Screen | 800x480 from `LCD_CAM` and its DMA, a line at a time at the panel's pixel clock. A refill that comes late shows as it does on the glass. |
| Touch | The GT911 with up to 5 fingers, and the CH422G that resets it and turns the light on, over I2C at its speed. |
| Rest | Timers, USB serial, watchdogs, flash writes, and the ROM's functions, from Espressif. |

## What isn't

- **There is no radio**, so no Wi-Fi or Bluetooth. Build without `WIFI_TEST_SSID` and the panel shows its
  made-up home. `--net` adds an Ethernet port, which the firmware has no driver for yet.
- **Without a network the firmware never lets drawing use internal memory**, so frames take longer than
  on a panel that is online. That is the firmware's, and a panel without Wi-Fi does the same.
- **Times are a model**, set from the manual and [compared with a panel](#how-close-it-is). It is no
  substitute for a last look at one.
- What the DMA reads from PSRAM is always what the processor wrote last. On a chip, a forgotten write-back
  of the cache shows old data.
- The SD card slot, CAN and RS485 have nothing on them, and pins don't raise interrupts.

## How close it is

| | Panel | Simulated |
|---|---|---|
| Frames a second on the glass | 39.02 | 39.0 |
| Filling the screen from the processor | 25 to 32 ms | 28.3 ms |

The simulated figures are of [`check`](check), not of the wall panel's own firmware. The panel's are
from that firmware's log. How long it takes to draw hasn't been compared yet.

On a four-core cloud machine it keeps up with the clock, within a tenth of a second or so.

## Trying it without the player

The firmware needs the player's repository, which isn't public. [`check`](check) doesn't: two small
programs for the same board, with the [`esp` toolchain](../README.md#building-the-firmware).

```sh
cd check && cargo build --release
../sim.py target/xtensa-esp32s3-none-elf/release/screen     # draws, and a square where it is touched
../sim.py target/xtensa-esp32s3-none-elf/release/timing     # how long instructions and memory take
```

They run on a board too, with `espflash flash --monitor`, to compare what they log. There `screen` shows
nothing, since it doesn't connect the chip's pins to the glass.

## Changing it

The patch is against the revision in `build.sh`, which leaves the source in `build/qemu`:

```sh
cd build/qemu && ninja -C build qemu-system-xtensa
git add --intent-to-add . && git diff > ../../qemu.patch
```

The numbers are at the top of `target/xtensa/timing.c`. `ESP32_TIMING="psram_read_over=60,branch_cycles=3"`
in the environment tries others without building.

`qemu.patch` is under QEMU's license, the GPL, version 2 or later. The rest is under this repository's.
Nothing of QEMU is in the firmware.
