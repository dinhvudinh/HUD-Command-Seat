# HUD Command Seat - adding pictures, seats and crew lines

All files below are CSV in `data/config/` and can be extended by other mods with a file of the same path
(Starsector merges them by their first column).

## Pictures: `hud_command_seat_images.csv`

Columns: `file,group,gender,align,notes`

- `file`: a PNG in `graphics/hud_command_seat/`, transparent background. It is shown at its own pixel size at UI
  scale 100% (frigate pictures are 400x400, the destroyer 300x200, the bridge 740x422).
- `group`: `frigate`, `destroyer`, `cruiser`, `capital` or `carrier` (several allowed: `cruiser|capital|carrier`).
  `default` is used for any group that has no picture.
- `gender`: `male`, `female` or `any`. The ship's captain's gender is used, else the player character's; `any` fits
  both; a group with no picture of the right gender uses all of its pictures.
- `align`: `center` (bottom centre of the screen) or `right` (bottom right, 100 px from the edge).
- A group with several pictures gives each ship a fixed one of them.

Tip: keep the pilots the same size across pictures (the frigate pilots are all 105 px across the shoulders).

## Crew seats: `hud_command_seat_seats.csv`

Columns: `file,seat,role,x,y,notes` - one row per seat of a multi-crew picture. `seat` is a unique id, `role` one of
`PILOT`, `COPILOT`, `HELM`, `WEAPONS`, `ENGINEER`, `SENSORS`, `XO` (or a new one), `x,y` the speaker's head on the
picture in pixels from its top-left corner. Pictures without seats have no crew chatter.

## Crew lines: `hud_command_seat_crew_lines.csv`

Columns: `id,role,event,line` - `id` must be unique. Tokens: `{system}`, `{weapon}`, `{side}` (bow / stern / port /
starboard), `{ship}`, `{count}`.

| Event | When |
|---|---|
| BATTLE_START | shortly after the HUD comes on |
| ENEMY_CLOSE | an enemy ship within 1600 |
| MISSILES | 3 or more enemy missiles within 900 |
| FIGHTERS | 4 or more enemy fighters within 1200 |
| SYSTEM_ON | the ship system is switched on |
| BIG_SHOT | a long-charging weapon fires |
| KILL | an enemy ship destroyed nearby |
| UNDER_FIRE | a heavy hit, with the side it came from |
| FLUX_HIGH | flux at 85% or more |
| OVERLOAD / VENTING | the ship overloads / starts venting |
| ARMOR / HULL / CRIT | armor under 50% / hull under 50% / hull under 25% |
| MODULE_LOST / ALLY_LOST / WING_LOST | a module, an allied ship or one of your fighters is lost |
| IDLE | no enemy near and nobody spoke for a while |
| VICTORY | no enemy ships left |

One line at a time; a more urgent one cuts in, a lesser one is dropped; each event has a cooldown.

## Crew lines from other mods

Append `String[] {event, token}` to the list stored in the combat engine's custom data under
`hud_command_seat_crew_events` (create the `List<String[]>` if it is missing). Any event of the table above can be
raised this way, and four more exist for a spinal-beam weapon: `LANCE_CHARGE`, `LANCE_FIRE`, `LANCE_BLOCKED` (token: the
number of friendly ships in the firing line) and `LANCE_DANGER` (token: the firing ship's name; it also shows a red
"CLEAR THE LANCE LINE!" callout). Lines for other new event names are ignored.
