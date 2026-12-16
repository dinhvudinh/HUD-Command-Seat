# HUD Command Seat 0.1.0

A cockpit / bridge view for Starsector 0.98.5a: while you fly a ship in combat, the bottom of the screen shows the
pilot in the cockpit, or the crew on the bridge, of that ship's size class. The HUD calls out your big weapons and ship
system, reacts to damage, and on multi-crew bridges the crew talk to you.

Requires **LazyLib**. Combat only, no campaign data: safe to add to or remove from a running save.

**[Download HUD Command Seat 0.1.0](https://github.com/dinhvudinh/HUD-Command-Seat/releases/download/v0.1.0/HUD-Command-Seat-0.1.0.zip)** (all versions: [Releases](https://github.com/dinhvudinh/HUD-Command-Seat/releases))

## Screenshots

Frigate - a single pilot:

![Frigate cockpit](screenshots/cockpit_frigate.jpg)

Destroyer - pilot and co-pilot:

![Destroyer cockpit](screenshots/cockpit_destroyer.jpg)

Carrier (also cruisers and capital ships) - the five-crew bridge at the bottom right:

![Carrier bridge](screenshots/bridge_carrier.jpg)

## Features

- **Cockpit / bridge picture by ship class**
  - Frigates: a single pilot (10 cockpit pictures; each ship keeps its own).
  - Destroyers: a two-seat cockpit (pilot and co-pilot).
  - Cruisers, capital ships and carriers: a five-crew bridge, shown at the bottom right.
  - Carriers are ships with built-in fighter bays and few guns for them (Condor, Heron, Drover, Mora, Astral...);
    with a carrier hullmod (Expanded Deck Crew, Recovery Shuttles, Defensive Targeting Array) battlecarriers such as
    the Legion count too.
  - Male or female pilot pictures follow your captain (helmeted pilots fit both).
- **Callouts** in a panel beside the pilot's head:
  - a long-charging weapon fired from the selected group: its name while it charges, then **SHOOOOT!!!!**;
  - your ship system: its name for as long as it runs.
- **Damage alerts**: MODULE LOST, ARMOR BREACHED (armor under 50%), HULL DAMAGED (hull under 50%) and a blinking
  WARNING: HULL CRITICAL (hull under 25%), with a red alert plate, warning stripes and red screen edges.
- **HUD shake**
  - Single pilot: every hit jolts the cockpit by its damage, heavy damage hardest. Under 25% hull only a light,
    uneven tremor of failing machinery stays between hits.
  - Crewed cockpits and bridges shake as a whole room: thrown away from the side that was hit, swaying back slower
    the bigger the ship, with a structural rattle, a rumble under sustained fire, flickering lights and falling sparks
    on heavy hits.
- **Crew chatter** (destroyer and bridge pictures): Pilot, Co-pilot, Helm, Weapons, Engineering, Sensors and XO each
  have lines for battle start, enemy contact, incoming missiles and fighters, kills, flux, overload, venting, damage,
  hits from a given side, losses and victory - shown as text above the speaker's head.

## Installation

1. Install LazyLib.
2. Unzip this archive into `Starsector/mods/` so that `mods/HUD Command Seat/mod_info.json` exists.
3. Enable **HUD Command Seat** in the launcher.

## Compatibility

- Works with any ship, vanilla or modded; it uses the ship's size class and fighter bays only.
- The pictures are drawn at their own size at UI scale 100% and follow the game's UI scale.
- Other mods can ask the crew to speak (see `MODDING.md`).

## Customising

Everything is data: pictures in `graphics/hud_command_seat/`, which picture goes with which ship class in
`data/config/hud_command_seat_images.csv`, crew seats in `hud_command_seat_seats.csv` and crew lines in
`hud_command_seat_crew_lines.csv`. See `MODDING.md`.

## Credits and AI disclosure

- **Pictures**: generated with Google Gemini (AI) from the author's own prompts, then cut out, cleaned and scaled by
  the author.
- **Code, crew lines and documentation**: written with the help of an AI assistant (Anthropic's Claude), directed,
  reviewed and tested by the author.

Source code is included in `src/`.
