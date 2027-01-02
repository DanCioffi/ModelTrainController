# Model Train Controller

A Hubitat app, written in Groovy, that turns model trains on and off on a schedule.

## Status

Written 2026-12-14 and running on the owner's hub the same day, with the tracks' virtual devices
created and working. Not yet confirmed there: schedules, the countdown tile, detection of devices
turned on or off by hand, levels, and the off when the master is turned off. Update this as they are.
The Shelly RGBWW and its channels work there (the owner, 2027-01-01, with a bulb on the outputs; no train run on them yet),
and so does turning the master on from a channel's page.

The app's version, 2.1.5 to begin with, is in `appVersion()` and the app's header: keep the two the same. Each
driver has its own in its header: the track driver began at 1.4, the contact sensor driver at 1.0, the ZEN56 driver at
1.0, the Shelly RGBWW driver at 1.0, the Channel driver at 1.0, the four Shelly Wave drivers at 1.0.

The owner's rule (2026-12-15): each time a change the owner asks for alters one of the Groovy files, add 1
to the last part of that file's version: 2.1.5 becomes 2.1.6, 1.4 becomes 1.5. When the owner asks for the
minor number to go up instead, the last part starts again at 0: 2.1.9 became 2.2.0; or where they name it, as with
2.2.73 becoming 2.3.1 (2026-12-22). Once per request, not per edit,
and only for a file that changed.

`ModelTrainControllerTrackDriver.groovy` is the driver behind every track's virtual device, and
`ModelTrainControllerContactSensorDriver.groovy` behind every sensor's (the owner preferred one of its own,
2026-12-15). They hold no logic: commands go to the app, and the app sets the device's state. Both go in Drivers
Code. `ModelTrainControllerZEN56Driver.groovy` (2026-12-20, required in the manifest since the same day) is different: a Z-Wave driver for a
real Zooz ZEN56 that makes four Generic Component Dimmer children, one train to each, labelled "Motor Control -
Track 1" to "Track 4" for the R, G, B and W outputs (1.1, the owner's names), numbered from the First track number
setting with no colour shown (1.2); Configure renames only labels the driver gave, Recreate Channels all four. Remove Other Children deletes children
another driver left, such as the built-in driver's white device.
Every change sends all four colour components at once from the levels it keeps (`sendLevels`), with the master level at
99 while any is on and 0 with none; a child shows only what the ZEN56 reports back. It needs the ZEN56's parameter 16
at 1 and never sends it; parameter 17 (animations) is always sent as 0. With it, the app needs no Color channel: each
child is an ordinary dimmer.
`ModelTrainControllerShellyRGBWWDriver.groovy` (2026-12-28, optional in the manifest) does the same for a Shelly Pro RGBWW PM
in its Lights x5 profile (`light`): five Generic Component Dimmer children, "Motor Control - Track n" from the First track
number setting, worked over the local network by Shelly's Gen2 RPC (`/rpc/Light.Set` and so on; no cloud, and no Matter by
the owner's choice). A child shows only what `Shelly.GetStatus` reports, read after each command and every few seconds.
Since 1.4 (2027-01-01) requests for several outputs go one at a time (`sendNext`), as Shelly allows 6 at once, and the Shelly
device has no On, Off or Set Level, only All Channels Off: each output's own device has them (the owner's choice), as are the
reading choices of 1, 3, 5, 8 and 10 seconds. With the master off an output refuses On and Set Level, never Off, and its
`message` says why (Channel 1.1, `setMasterSwitchState` with "is on" or "is off", sent by the app's `tellMaster` every minute and before each on; forgotten
after 3 minutes of silence). Its `tile` is a pixel in size until it finds itself on a dashboard, as it covered the device's own page (2.4.11).
The same command with on or off, Set Master Switch State on the output's page, works the real master (Channel 1.2, 2.4.12,
2027-01-01): its `masterSwitch` becomes "turn on" or "turn off", which the app's `masterAsked` acts on and answers.
Reboot (1.6) turns every output off, then restarts the Shelly.
Each Shelly has a dashboard tile (driver 1.7, Channel 1.3, app 2.4.17, 2027-01-01, `/shelly` mappings, `shellys`), two tiles high:
red Offline, yellow Startup (from Reboot until it is back, and its first 30 seconds of uptime), green Online, with each
channel Online or Offline. The app is given only the outputs, so the driver puts the state in each output's `shelly`
attribute, the tile hangs on the output's parent (`getParentDeviceId`), and the page goes back through `setShellyTile`. The app adds it by itself, within a minute of first seeing a
Shelly (`addNewShellys`); Add Status Tile on the Shelly's page puts back one taken off, and `message` says if it was there.
It takes an Ethernet and a Wi-Fi address (1.5, 2027-01-01, `ipAddress` and `wifiAddress`): Ethernet first, Wi-Fi when that does not
answer (`anyReply`), and Ethernet tried again each minute (`tryEthernet`). `connection` shows which is in use.
An output that is off shows level 0 (1.3, 2026-12-31), and comes back on at the level kept in `lastLevel`.
Configure writes into each output an off after Safety off hours (`auto_off`, 12 by default, to match the app's longest-run
limit) and `initial_state` off, so the Shelly stops a train without the hub. Each output's current (`light:n.current`) is on the parent device, `current1` to `current5`, `trackCurrents`, and the total as `amperage` (1.1), and from 1.2 on each output's own device as `amperage`: the children are on `ModelTrainControllerChannelDriver.groovy` (2026-12-28, Model Train Controller Channel, 1.0, required in the manifest), a component dimmer with `amperage` and a `tile` the app sets through its `setTile` command, falling back to Generic Component Dimmer if it is missing; Recreate Channels remakes children left on that. The Shelly's authentication must be off.
It runs on the owner's Shelly, with the output voltages right by meter (2027-01-01). The outputs switch the negative side, so
measure from the supply's + to the output: from the supply's - the readings are wrong, about 5 to 6 V even with the output off.
The board between the Shelly and five tracks (fuse, flyback diode and LED per track) is the KiCad 10 project in
`pcb/Shelly-Track-Board` (2026-12-28), Gerbers included. Its `tools/make_board.py` makes the schematic and board:
change the layout there and run it again rather than editing the board by hand.
Four Z-Wave drivers for Shelly Wave LR devices (2026-12-28, 1.0, optional in the manifest), from Shelly's documentation
pages, none yet run on a device: `ModelTrainControllerShellyWave1PMDriver.groovy` (the 1PM LR and the 1PM Mini LR, which share
their parameters: a relay with `power` and `energy`), `...Wave2PMDriver.groovy` (two Generic Component Metering Switch
children, " - O1" and " - O2", for endpoints 1 and 2), `...WaveDimmerDriver.groovy` (a 120 V AC lamp dimmer: lighting only,
never a train, as an Accessory with Control Type Dimmer; its schematic and parts list are
`documents/Shelly-Wave-Dimmer-Layout-Lighting-Wiring.png`) and `...WaveI4DCDriver.groovy` (four Generic Component Contact
Sensor children, " - Input n", for endpoints 2 to 5, with the inputs set to switch mode so they report a state for Sensors).
Each output's Safety off is written into the Shelly (auto-off in seconds, at most 32535, so 9 hours), auto-on never, and off
after a power cut. The normally-open-or-closed parameters (23, 24) are never sent: set wrong, off would power the train.

The namespace is `modelTrainController`, and device ids begin `modelTrainController-`. Do not change
either once the app is in use: it would cut the virtual devices and dashboard tiles off from the app.
The GitHub repository is DanCioffi/ModelTrainController. The folder on the owner's PC is still called
TrainOperations, the app's first name.

`ModelTrainController.groovy` is the whole app: one page, a master virtual switch, and the tracks, up
to 200 tracks and sensors combined, fixed in `mostInAll()` (2026-12-15; the page no longer sets a maximum). It
starts with track 1 and offers the next only when the last is complete. The page is six rows (four from 2026-12-18), each a button that opens
or closes it (`groupRow`, `atomicState.openGroups`): Master Switch, Tracks & Devices, Accessories, Sensors, Layout Map and Everything
Else, with Tracks & Devices the only one open when the app is opened.

**Accessories** (2026-12-22, 2.3.1: "It works just like tracks with a light red color") are tracks: numbered with them in
`atomicState.tracks`, with every track setting and behaviour, and listed as well in `atomicState.accessories`
(`accessoryList()`, `isAccessory()`, `plainTracks()`). Only the page tells them apart: their own row (`itemRows(true, …)`,
the same code as the tracks' row), their own device list `allAccessoryDevices` (`allDevices()` is both lists; `freeDevices`
offers each kind only its own list, `listed()`), Add another accessory, Remove all accessories, the default name
"Accessory n", and tiles in `accessoryColour()`, light red #f08080 unless chosen by the row's own colour picker
(`tileColour(n)`). Sensors may control them, as they are in the tracks' list. It was first a parent with a
child app per track; the owner asked for a single app the same day, so do not split it again.

## What it does

Model trains are plugged into switches, relays or motor controls that Hubitat controls. The app's
whole job is to decide when those go on and when they go off, and to be trustworthy about the off.

- **Master switch.** On, the tracks may run; off, every track shuts down and stays down. It can have a
  daily start and end time. They act as the moment passes, so turning it by hand holds until the next.
  It also turns off once it has been on for the longest-run limit (2026-12-21, 2.2.71, `masterLimitAt`, `masterOnAt`,
  with `everyMinute` as the second timer), and its tile counts down in hours, minutes and seconds to the earlier of that
  and its end time, or to its start time while off. For that it is on the track driver, not the hub's Virtual Switch:
  2.2.71 replaced the old master once (`masterReplaced`), on or off as it was, taking its tile off the dashboards;
  `initialize` keeps the device in a local, as the hub can return a deleted device straight after (2.2.72). Its
  commands reach `trackOn` and so on, which hand them to `setMaster`; every turn of the master goes through `setMaster`.
  Its tile is the track tile's page (`/master` mappings) with `hms` set, hours always shown, on a green
  background, `masterGreen()` (2.2.73; the dashboard's own colours before).
  Its **list of devices** (2027-01-01, `masterList`) offers only those chosen for tracks, accessories and sensors (2.4.16; any
  device on the hub in 2.4.15, which the owner did not want), each ticked by itself once, when it first appears
  (`followDeviceLists`). One given to no track goes on directly before the tracks, and off 5 seconds after them, as it may
  be the plug on their power supply; `everyMinute` repeats an off up to five times until the device reports it. Turned by
  hand in between, it is left alone. A track's device is worked only through its track, ticked or not. A sensor's relay
  is never turned on, as that is a trigger, nor is the parent of a track's device (`masterDeviceProblem`).
- **Perpetual** tracks, for effects: on at once with the master and off with it. No start status,
  delays, run time or schedule, and by the owner's choice no longest-run limit.
- **Devices** are picked once for the whole app, then given out: each track is offered only those no
  other track has. A device never belongs to two tracks, and a track has only one device (2026-12-15), except a colour
  device (2026-12-20, 2.2.67).
- **Color channel** (2026-12-20, `t3_channel`): a track whose device has `setColor`, such as the ZEN56, can take one
  channel, Red, Green, Blue or White, or All (the whole device, as before). Up to four tracks share such a device, each on
  its own channel (`freeDevices`, `sharedWith`). White (2.2.68) also names the device the hub makes for the white channel
  (`t3_whiteDevice`, `whiteDevice()`), which no other track may have: `sendMix` sets its level after every colour command,
  and keeps the colour device on at 1% (saturation 0) while only white runs, as one Hubitat owner found the white device
  does nothing with it off. A White train is on only while both devices are (`isOnNow`). Hubitat gives an app no per-channel command, so `sendMix` sends the colour
  mixed from every running train on the device by `setColor` (hue, saturation, level), and `off()` once none is running.
  The hue's 100 steps can leave about 2% of a running channel's level on one meant to be off. Parameter 16 at 0 gives each
  channel a device of its own instead. The owner's notes are in `documents/RGBWControlNotes.docx`. The
  device turned on or off by hand is every track on it turned on or off; `deviceHandler` asks `justCommanded` of all of
  them before any acts. `repeatOff` reads a channel's level back from the device's hue, saturation and level.
- **Control Type**, per track: Outlet, Switch (the default), Motor Controller, Dimmer or Relay. (Contact
  Sensor was one for a day; a track saved with it reads as Switch.)
  Outlet and Relay work as Switch does, and only name the virtual device differently. Motor Controller (first
  called Motor Control, which is still read as it) and Dimmer behave alike:
  any of the track's devices with a `setLevel` command, such as the Zooz ZEN56 RGBW dimmer, gets a 0 to
  100% setting and is turned on with `setLevel()`, never `on()`. Everything else gets plain on and off.
- **Virtual device names** are "Virtual " + control type + " - " + the track's name, the owner's
  pattern (the real device's name until 2026-12-15), and follow a change of either. A label edited on the device's own page lasts until one of
  those changes. The
  device name is kept the same as the label. The type is always Model Train Controller Track, whatever the
  control type: do not add a driver per type.
- **State**, On (the default) or Off, per track, above the Start Delay (2026-12-18, `t3_state`, `stateOff()`; it replaced a
  start status fixed at On). On, the track starts when the master is turned on or, with a schedule, when its window
  begins. Off, it never starts or cycles by itself: only a sensor, its virtual device or its real device turns it on,
  its own times count as 0, and a run by hand lasts until turned off, the schedule or master ends, or the longest-run
  limit. Changed to Off during its own cycle, it stops.
- **Start Delay** in minutes and seconds (seconds 2026-12-18, `t3_startDelaySeconds` and so on), on every track: how long after that moment the track
  turns on, so tracks can be staggered. Turning a track on by hand does not wait for it.
- **Run time** in minutes and seconds; 0 is continuous, up to the app's longest-run limit (12 hours unless
  changed; hours and minutes since 2026-12-21, `maxHours`, `maxMinutes`).
- **Delay time** in minutes and seconds off between runs; 0 means run once. Not the same as the start delay.
- **Schedule**: a window between two of set time, sunset and sunrise, on chosen days.
- **Track virtual device**: shows whether the track is on, and is the manual override, from a
  dashboard too. Its level sets all the track's dimmers. Only `showTrack()` sets its state.
- **On or off by hand** at the outlet itself is detected by `deviceHandler`. On starts the track's on
  cycle, as it does from a dashboard; off stops it once all the track's devices are off, and it stays
  off. Off from a dashboard is different by the owner's choice: the track waits out its delay time,
  counting down on the tile, and goes on again. With the
  master off, a device turned on is turned off again. Reports within 10 seconds of the app's own
  command are not trusted to be a person.
- **Sensors** (2026-12-15), a numbered list below the tracks laid out as theirs is, from the Contact
  Sensors and Relays section (a contact is triggered by closing, a relay by turning on). Each has sensor 1
  and an optional sensor 2, each with a virtual device named as the owner types it, and controls one track,
  picked by its virtual device's name. Sensor 1: with the master on, its delay time and then its run time
  (minutes and optional seconds), then off; triggered during its own run, the run time starts over; a run
  of the track's own is left alone. Sensor 2 turns the track off if it is running and on (its own run)
  if not. A sensor never commands a device: it puts the track into its delay or running phase with its own
  times (`sensorDelay`, `sensorRun`, cleared when the track goes off or rests), so every off protects it. When
  the sensor's run ends, `endSensorCycle` puts the track back where it was, saved in `beforeSensor`: resting or in its
  Start Delay, timed from when that began; otherwise off (2026-12-15), and the sensor is marked done (`s3_done`).
  Its next trigger then does what its State After its Cycle setting says (2026-12-16): Start a New Cycle (the normal trigger),
  Continue the Last Cycle (the track's own cycle: left alone if under way, begun if off) or Stop the Cycle (off, and sensor 1 is
  held, `s3_held`, until it opens, so a train still over it never runs the track). Stop also acts at once when the
  sensor's run ends, rather than the track going back to its own cycle (2026-12-16), and both tiles show "Stopped by"
  and the sensor's name (`stoppedBy`). A track so stopped stays
  stopped (2026-12-16): no sensor or schedule starts it, only the master turned off or on (which
  clears `stoppedBy`) or its virtual device or real device turned on (`setPhase` clears it on any phase but off); the trigger after that is normal again, and the master turned off or on clears the mark. Sensor 1 still closed (a relay
  still on) when the run ends, as with a train stopped over it, counts as that next trigger: a contact sends nothing
  while it stays closed.
  On the page the two are Sensor Device 1 and 2 (2026-12-16). A fourth State After its Cycle choice, Hold (`s3_holding`):
  the track stays on and Device 1 is ignored until Device 2 is triggered, or the master turned off or
  on. Device 2 may be Device 1's own sensor, subscribed once; its trigger is then Device 2's only while holding. Device
  2 does On, Off or Toggle (`s3_action2`, Toggle by default), and turns on after its own delay for its own run (`s3_delay2Minutes`, `s3_run2Minutes` and seconds;
  a run of 0 is the track's own run; its delay also comes before an off, by `offAfterDelay`), marked `sensorFromDevice` 2 so its end only puts the track back.
  With the master off (2026-12-17) a sensor ignores its device altogether, Device 2 included, and its virtual device and
  tile show it open; `masterHandler` shows every sensor again when the master changes.
  Hold keeps the track on (2026-12-18, 2.2.63; 2.2.61 wrongly turned it off), for a crossing gate: `startHold` makes the run
  as long as a run may be, so it still has an off. Device 2 then ends it, Off or Toggle after its delay, On after its delay
  and run. With no Device 2 it goes off.
  A sensor triggered again within 2 seconds is ignored as the same pass (2026-12-18, `s3_lastTrigger1`): contacts bounce.
  The light on its tile is a push button (2026-12-18, `sensorTilePressed`): a press is a trigger under the same rules, and
  while holding it is Device 2's, whichever sensor that is.
  With Hold and a Device 2, the two are one cycle (2026-12-18, `bothUnderWay`): Device 1 fires once and is ignored until
  Device 2 has been triggered and its own delay and run are over. Sensors had hours from 2026-12-16 to 2026-12-18; the
  owner had them removed, and any still saved are ignored.
  Only sensor 1's virtual device goes on dashboards. Settings are `s3_sensor1`, `s3_name1` and so on.
- **Dashboard tile**: the device's `tile` attribute, for the Attribute template. It holds an iframe of
  a page the app serves through `mappings` (so OAuth must be enabled), with a working switch and a
  countdown, "4:59 to Off". The browser counts the seconds; the hub sends an event only when the track
  changes.

- **Layout map** (2026-12-29, 2.4.1): a page at `/map` (`mapHtml`) showing the owner's drawing, a file in File Manager
  (`mapPicture`, layout.png), with a dot for each real sensor, Device 2 included (`3b`), green while triggered and fading
  for 30 seconds (`s3_seen1`, set in `sensorHandler` with the master on). Dots are dragged to their places (`s3_map1`, in
  ten-thousandths of the drawing). A stretch of track is named by clicking points along it (2.4.9; three clicks before): the browser traces the way
  between them from the drawing's own pixels (`findWay`, steps that turn only a little, so it goes straight over crossings),
  saved in `atomicState.mapSections` and linked to a track for its state and countdown. Since 2.4.19 (2027-01-01) **accessories and
  signals** (`atomicState.mapItems`, `mapItem`, `mapKinds`; the page's `KINDS` has their pictures, colours and sizes and must list the same
  kinds) replace the signals of 2.4.1 to 2.4.18, which were removed at the owner's word. One is picked from a list, dragged on and named; Save then
  makes its device, the hub's own Virtual Switch (`-item-n`) with the typed name, and a Switch tile for it on the ticked dashboards
  (`wantedTiles`, group `map`). Deleting it from the map deletes device and tile. They are drawn to scale from `mapInches`, 96 for the
  owner's 72 by 96 inch layout, as footprints, but signals with heads and crossing gates with an arm, down or upright. Sizes marked `guess` were not
  published; each item's own can be changed on its form. A signal is red, or a gate down, while its own switch is on or what its head `follows`
  is: a track (`t3`), a Control Point (`p7`, a reed switch's virtual switch) or a sensor's dot; worked out in the page (`aspect`), so no
  timer runs on the hub. With the master off, those that follow something show red on the railroad and green on the road, gates up. The
  Pennsylvania's round heads are three white lamps: level for stop, at 45 degrees up to the right for approach, upright for clear. The owner's MTH traffic signals (2.4.21, 2027-01-02)
  are one item with two heads of three lights, which follow nothing: its switch lights them, and a Virtual Button (`-item-n-next`, "... Next")
  moves them on through the page's six `STEPS` (`trafficPushed`, `mapStep1` and so on). Turned on, they begin at step 1; off, they are dark. The app never turns
  these switches on or off, and none is tied to a real outlet: that is for a rule.
  The page's text is in two methods, as Groovy allows 65,535 bytes in one. Since 2.4.6 (2026-12-30)
  it is a dispatcher's panel: `drawBoard` redraws the drawing, still black on white in File Manager, as white track on black,
  and a named stretch is lit only while its track is on (green) or waiting (amber). Boxes on the map and its dashboard show
  or hide the names and each kind of accessory there is on it (`atomicState.mapHidden`, `mapShow`), the same everywhere. Since 2.4.7 (2026-12-30) names on
  the map are the owner's own ("team track or staging track"), not the app's tracks', which only light a stretch if chosen; a
  name is moved by dragging (`label`, `mapLabel`), and removing one never touches the drawn track. A stretch is lit by
  colouring the panel's own white pixels (`light`, `centred`), never by a line over them, which wobbled. Since 2.4.8
  (2026-12-30) a name is dragged at any time, with no button pressed first, and nothing about sensors is on the map unless Show
  sensors on the map (`mapSensors`, off by default) is on in the app: the owner does not need them yet. Their places are kept. Since 2.4.9
  (2026-12-30) a track is named from a row with a list of them, Add a New Track first, by clicking as many points along it as
  wanted, the last the start again for a loop, then Save; `findWay` goes from each point to the next, carrying on the way it was
  heading. Only the buttons of what is being done are shown. The map commands nothing. Its dashboard tile
  hangs on a virtual device of the contact sensor driver (`-map`), where it can only be looked at; changes are made on the
  page itself. Since 2.4.2 (2026-12-29) the map has a dashboard of its own (`mapDashboard`, made as "Layout Map",
  `updateMapDashboard`), all of it if empty, and is taken off the trains' dashboards where 2.4.1 put it. Sensors and signals
  may stand up to 8% of the drawing's width outside it (`MARGIN`; 7 inches on the owner's, 22.7 pixels to the inch), so
  their places can be below 0 or over 10000. The drawing is `documents/layout.png`, cleaned up from
  `documents/demolayout.pdf`, both in the repository at the owner's word (2026-12-29).

- **Dashboards**: the owner ticks which of the original Hubitat Dashboards (not Easy Dashboards, by their
  choice) get the master and track virtual devices and their tiles, or names a new one. Done starts
  `updateDashboards()`. Tiles: the countdown page for the master (a Switch tile until 2.2.71), the countdown for each track, Dimmer as well
  for a track with a level, a Dimmer tile of each real device with a level on a Motor Controller track (2026-12-20, 2.2.69,
  for the ZEN56 driver's channel devices; never taken off again by the app), or for one that has a `tile` attribute and
  `setTile`, such as a Shelly output, the app's own page instead, two tiles high (`tall`, laid out by `withTiles` in rows
  of their own), with its switch, a level slider and its current, polled every 5 seconds (2026-12-28, 2.3.2, `/device`
  mappings, `tiledDevices`, `showDeviceTiles`); it works the device directly, as the Dimmer tile does, and for each sensor's first virtual device an Attribute tile of `tile`: a light for sensor 1's own cycle only, red until triggered, yellow in its delay, green in its run, counting down each (2026-12-15). Sensor Device 1's run counts down to its State After its Cycle, "2:10 to Hold" (2026-12-17, `sensorRunsTo`); a run of Device 2's to Off. Otherwise its text is Off, or Master is off (2026-12-17; the owner tried the track's next change and chose this). Its background is sensor 1's own state: dark green triggered (#347739), otherwise red (2026-12-16), now the colour chosen at the top of Sensors, `sensorColour()`, the tracks' `trackBlue()` until one is (2026-12-17). Every red on
  the tiles is the dashboard's own off-switch background, read from the layout's `customColors` into `atomicState.offRed`
  by `noteOffColour`, #d32f2f until one is found.
  That page covers the whole tile, its title hidden by the CSS block and its name drawn by the page itself. A marked block in the dashboard's custom CSS wraps long names on those tiles,
  by hiding the title and drawing the name again in `::after`; allowing the title itself to wrap did not work. The track countdown and sensor
  tiles colour themselves from inside (`fillTile`, 2026-12-17), as the page and the dashboard are both the hub's, in
  `trackBlue()` and `sensorColour()`, chosen by browser colour pickers at the top of Tracks & Devices and of Sensors (Hubitat has
  no colour input) that post to the `/colour` mapping. The CSS block sets no colour (2026-12-18): its rules go by tile
  number, which moving or deleting tiles can change, and the owner wants only these tiles coloured, not the master or others. `fillTile` also colours the same device's other tiles on the
  dashboard, such as a track's Dimmer tile, found by the name in their titles (2026-12-18). A device's tile counts as
  present whatever template it has been given (`tileKind`: the app's page or a control), so Add Tiles to the Dashboard (first called Put back tiles) adds no second one.

The dashboard code uses the hub's own undocumented pages through 127.0.0.1:8080, as there is no supported
way. Keep it to these rules: only ever add, except by Delete Tiles, by Arrange Tiles and that the tiles of the app's own deleted virtual devices are
taken off every dashboard (2026-12-15); never write a device list or layout that was not first read
successfully, save a copy in File Manager before the first change, and let no failure reach the trains.

  New tiles go at the top (2027-01-01, 2.4.13; below everything until then): the master and tracks, accessories from a new
  row, sensors from another, and what was there moves down together (`withTiles`),
  except the master's tile, which comes back up to the top (2.4.14). **Delete Tiles** (the same day, `deleteTiles`)
  takes the app's tiles of the ticked kinds, Tracks, Accessories and Sensors, off the chosen dashboards after a second click; the
  devices and the master's tile stay, and only Add Tiles to the Dashboard puts them back.

  **Arrange Tiles** (2027-01-01, 2.4.18, `/arrange` mappings, `arrangeHtml`) is a page for each ticked dashboard where every tile,
  the app's or not, is dragged to a new place, as the hub's own dashboards have no drag and drop. Save changes only `row`
  and `col`, refuses if the dashboard is no longer as the page read it, and first keeps a copy in File Manager
  (`...-before-arranging.json`). Dropped mostly on one of its own size a tile changes places with it; otherwise what is in the way moves down.

- **Removing** (2026-12-15): each track and sensor has Remove, and the page has Remove all tracks, Remove all
  sensors and Delete everything (tracks, sensors, every virtual device of the app, the master included), each
  confirmed by a second click. All take the deleted devices' tiles off the dashboards, through `removeTiles()`.

Each track is a four-phase machine (off, delay, running, resting). Change the phase before commanding
a device: `deviceHandler` tells the app's own commands from the owner's by comparing the two. The app
uses `atomicState` only; do not add `state` beside it. Track 3's settings and saved values are all
named `t3_...`; go through `setting()`, `saved()` and `save()`. Timers are shared handlers told apart
by `data.track`, so they need `overwrite: false` and must tolerate firing late.

## The platform, and what it forbids

Hubitat Elevation runs apps in a **sandboxed subset of Groovy** on the hub itself. This is not a
normal JVM and not a normal Groovy script:

- No file system, no `new File(...)`, no threads, no arbitrary `import`. If a solution needs any of
  those, it is the wrong solution for this platform.
- Methods must finish quickly. The hub kills long-running work, so never sleep, busy-wait, or poll
  in a loop to pass time - hand the wait to `runIn()` and return.
- There is no local build and no compiler here. Code is checked by pasting it into the hub's Apps
  Code editor and saving; a syntax error shows up there, not in Visual Studio.
- Persisted data is `state` (a map saved between executions) and `atomicState` (written through
  immediately, for values a second execution may read mid-flight). User choices live in `settings`,
  written by `input` elements, and are read-only to the app.

## App structure

A Hubitat app is one Groovy file with a `definition()` block, a `preferences` block listing its
pages, and lifecycle methods the hub calls:

- `installed()` - first save. Usually just calls `initialize()`.
- `updated()` - every later save. Must `unsubscribe()` and `unschedule()` before calling
  `initialize()`, or old subscriptions and old schedules survive alongside the new ones. Stale
  schedules are the most common cause of a train turning itself on at the wrong hour.
- `initialize()` - the one place that sets up subscriptions and schedules.
- `uninstalled()` - leave the trains off, not mid-run.

## Scheduling

- `schedule(cronExpression, "handlerName")` for recurring times. Hubitat's cron is Quartz-style, so
  it has a **seconds field first** and uses `?` for the day-of-week or day-of-month it is not
  constraining: `"0 0 19 * * ?"` is 7:00 pm daily.
- `runIn(seconds, "handlerName")` for a one-shot delay. It replaces any pending call to the same
  handler unless `[overwrite: false]` is passed - usually the behaviour you want, since it makes a
  re-save idempotent.
- `runOnce(dateTime, "handlerName")` for a single future moment.
- Time inputs come back as ISO strings, not dates. Turn them into today's instant with
  `timeToday(settings.startTime, location.timeZone)`, and always go through `location.timeZone`
  rather than the JVM default.
- Sunrise and sunset shift daily. Re-derive them each day inside the handler rather than computing
  one cron expression at install time and trusting it in June.

Name every handler as a string, not a closure reference, and keep handlers small enough that reading
one tells you what the trains will do.

## Devices

Select devices with a `capability.switch` input rather than hard-coding them. That input cannot
exclude a device, which is why the tracks choose from an `enum` built out of the app's one list.

Command each device on its own, so one that fails does not stop the rest, and treat a missing or
removed device as a normal condition, not an error - people unplug things.

## Logging

Follow the platform convention: a `logEnable` boolean input, `if (logEnable) log.debug "..."` for
detail, and `log.info` for the events an owner would want in the log a week later - each on and each
off, with which schedule caused it. Turn debug logging off automatically after half an hour with
`runIn(1800, "logsOff")`, so a hub left in debug does not fill its log.

## Deploying and testing

There is no test suite and no `dotnet test` equivalent. The loop is: edit here, paste into the hub's
Apps Code editor, save, then watch Logs while the schedule fires. When a change is hard to observe,
shorten the interval temporarily rather than waiting for 7:00 pm.

It is published through Hubitat Package Manager (2026-12-15): `packageManifest.json` beside the app points at
the raw GitHub URLs of the app and its drivers, and the app's `definition()` has a matching `importUrl`. Keep the
manifest up to date with every change: its `version` is the app's, `dateReleased` the day, and `releaseNotes` says
what changed, so HPM offers the update. Its `id` values must never change, or HPM sees a different package.
`repository.json` (2026-12-29) lists the package for HPM, added there as a custom repository, so that Match Up can find
a copy that was pasted in by hand; the app is not in HPM's public list.

Every change also adds a row to `documents/RevisionHistory.docx` (2026-12-16): its version, the day and one sentence
saying what changed, with the "As of" line under the title brought up to date, in the same commit.

## Safety

These switches carry power to motors and transformers on a layout nobody is watching. An app bug
that leaves a train running all night is a physical problem, not a log entry. So:

- Off is the safe state. If the app cannot tell what it should be doing, it turns things off.
- Every on must have a scheduled off that does not depend on the same timer firing correctly - a
  maximum run time enforced separately is worth the extra code. The one exception is a perpetual
  track, which the owner asked to have run whenever the master is on.
- `uninstalled()`, and a disabled app, leave the trains off.

## Conventions

- Prose comments that say why, with the date of the decision, in the style used across the sibling
  `ConferenceManagement` project. A comment that restates the code earns nothing.
- Two-space indent, and the Hubitat idiom (`settings.foo`, `state.foo`) over clever Groovy.
- This folder sits under Visual Studio 2026 for convenience only. Nothing here is a .NET project,
  and no `.csproj`, `.slnx`, or `global.json` belongs in it.
