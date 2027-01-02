/**
 * Model Train Controller - model train tracks, run from one master switch, with their sensors: 200 of the two in all.
 *
 * Version 2.4.21, also in appVersion() below. The driver has its own number.
 *
 * One app holds every track (2026-12-14, first limited to 12, then 200 with the sensors, 2026-12-15). Each track
 * has a number, from 1 up, and everything belonging to it is saved under that number: the settings t3_name, t3_devices,
 * and the atomicState values t3_phase, t3_phaseStarted are all track 3's.
 *
 * A track is always in one of four phases:
 *   off      - not running, and nothing pending
 *   delay    - waiting out the start delay
 *   running  - the devices are on; the only phase in which they are
 *   resting  - between runs, waiting to run again
 * Each track has a virtual device, from ModelTrainControllerTrackDriver.groovy, which is on in "running" and off in the other
 * three. It passes its commands to trackOn, trackOff and trackSetLevel here, and showTrack is all that sets its state.
 *
 * Everything saved goes in atomicState, never state: timers can overlap, and the two share one store, so a late save
 * of state could undo a phase change.
 */
definition(
  name: "Model Train Controller",
  namespace: "modelTrainController",
  author: "Model Train Controller",
  description: "Runs model train tracks from a master switch, each on its own schedule",
  category: "Convenience",
  singleInstance: true,
  iconUrl: "",
  iconX2Url: "",
  // Where Hubitat Package Manager, and the editor's Import, fetch updates from (2026-12-15).
  importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainController.groovy"
)

preferences {
  page(name: "mainPage")
}

// What the dashboard tile's own page asks of the app. The hub refuses any request without the app's access token.
mappings {
  path("/track/:n") { action: [GET: "tilePage"] }
  path("/track/:n/state") { action: [GET: "tileState"] }
  path("/track/:n/turn/:to") { action: [POST: "tileTurn"] }
  // A sensor's light, with its countdown (2026-12-15).
  path("/sensor/:c") { action: [GET: "sensorTilePage"] }
  path("/sensor/:c/state") { action: [GET: "sensorTileState"] }
  path("/sensor/:c/press") { action: [POST: "sensorTilePressed"] }
  // The master's tile, a switch and its countdown (2026-12-21).
  path("/master") { action: [GET: "masterTilePage"] }
  path("/master/state") { action: [GET: "masterTileState"] }
  path("/master/turn/:to") { action: [POST: "masterTileTurn"] }
  // A Motor Control device's own tile, its switch, level and current (2026-12-28).
  path("/device/:id") { action: [GET: "deviceTilePage"] }
  path("/device/:id/state") { action: [GET: "deviceTileState"] }
  path("/device/:id/turn/:to") { action: [POST: "deviceTileTurn"] }
  path("/device/:id/level/:v") { action: [POST: "deviceTileLevel"] }
  // A Shelly's own tile (2027-01-01).
  path("/shelly/:id") { action: [GET: "shellyTilePage"] }
  path("/shelly/:id/state") { action: [GET: "shellyTileState"] }
  // The layout map (2026-12-29).
  path("/map") { action: [GET: "mapPage"] }
  path("/map/state") { action: [GET: "mapState"] }
  path("/map/place") { action: [POST: "mapPlace"] }
  path("/map/item") { action: [POST: "mapItem"] }
  path("/map/name") { action: [POST: "mapName"] }
  path("/map/forget") { action: [POST: "mapForget"] }
  path("/map/label") { action: [POST: "mapLabel"] }
  path("/map/show") { action: [POST: "mapShow"] }
  // Arrange Tiles (2027-01-01).
  path("/arrange/:id") { action: [GET: "arrangePage"] }
  path("/arrange/:id/save") { action: [POST: "arrangeSave"] }
  // The colour picker on the app's page (2026-12-17).
  path("/colour") { action: [POST: "tileColourChosen"] }
}

// The owner's numbering, begun at 2.1.5 (2026-12-15), its minor number raised at their word. Shown in the page's title
// and at its foot, and logged on each save.
private String appVersion() {
  return "2.4.21"
}

// --- The page --------------------------------------------------------------------------------------------------

def mainPage() {
  boolean tilesReady = haveAccessToken()
  followDeviceLists()
  // The hub does not say whether the page is newly opened or shown again after a change. Shown again, a setting has
  // just changed or a button was clicked; opened from the app menu, neither (2026-12-16: "Sensor 1 is open when I
  // enter the app"). Then it opens with everything closed. A long while since it was last shown counts as opening too.
  String shape = settings.toString().hashCode().toString()
  long since = now() - ((atomicState.pageShown ?: 0) as Long)
  // Never after a button, however long the page stood open before it: an Edit clicked after ten minutes was closed again
  // before it was shown (2026-12-18: "I click Edit Track 3 and nothing is displayed").
  // The button's time rather than a mark the next page wipes: the hub may draw the page more than once for one click.
  boolean opened = now() - ((atomicState.buttonAt ?: 0) as Long) > 15000 &&
                   ((shape == atomicState.pageSettings && since > 5000) || since > 10 * 60 * 1000)
  if (opened) {
    atomicState.openTrack = 0
    atomicState.openSensor = 0
    // The tracks' row open, the others closed (2026-12-18: "leave open the 2nd row when the app opens").
    atomicState.openGroups = ["tracks"]
  }
  atomicState.pageSettings = shape
  atomicState.pageShown = now()
  debug "page ${opened ? "opened, all closed" : "shown again"}, open track ${atomicState.openTrack}, open sensor ${atomicState.openSensor}"
  dynamicPage(name: "mainPage", title: "Model Train Controller ${appVersion()}".toString(), install: true, uninstall: true) {
    List tracks = trackList()
    int open = openTrack()

    if (atomicState.driverMissing) {
      section {
        paragraph "<b>The tracks cannot run yet.</b> Add ModelTrainControllerTrackDriver.groovy and, for the " +
                  "sensors, ModelTrainControllerContactSensorDriver.groovy under Drivers Code on the hub, then come back " +
                  "here and click Save or Done."
      }
    }

    saveSection("saveTop")

    // Four rows, each opened and closed by its own button (2026-12-18: "a table ... with 1 column and 4 rows").
    // Hubitat cannot put settings inside a table, so each row is a button with its sections below it when open. A
    // setting in a closed row is kept as it was.
    groupRow("master", "Master Switch", masterStatus())
    if (groupOpen("master")) section("<b>Master switch</b>") {
      input(name: "masterName", type: "text", title: "Name of the master switch",
            description: "Shown on dashboards and in the device list", defaultValue: defaultMasterName(), required: true)
      paragraph "${masterName()}: <b>${masterStatus()}</b>"
      input(name: "masterTimes", type: "bool", title: "Turn the master switch on and off at set times every day",
            defaultValue: false, submitOnChange: true)
      if (settings.masterTimes) {
        input(name: "masterStartTime", type: "time", title: "Start time: turn everything on", required: true)
        input(name: "masterEndTime", type: "time", title: "End time: turn everything off", required: true)
        paragraph "You can still turn the master on or off by hand. Turned on by hand, it stays on until the next end time."
      }
      // Only the devices chosen for the tracks, the accessories and the sensors, in a list like the sensors' own
      // (2.4.16, 2027-01-01; 2.4.15 offered every device on the hub for a few hours). They are ticked by themselves.
      Map choices = appDevices().collectEntries { [(it.id.toString()): it.displayName] }
      if (choices) {
        input(name: "masterList", type: "enum", title: "Devices the master switch turns on and off",
              description: "The devices chosen for tracks, accessories and sensors. New ones are ticked for you",
              options: choices, multiple: true, required: false, submitOnChange: true)
        masterDevicesNotes()
      } else {
        paragraph "Devices you choose for tracks, accessories and sensors will be listed here for the master switch."
      }
    }

    groupRow("tracks", "Tracks & Devices", countOf(plainTracks().size(), "track", "tracks"))
    if (groupOpen("tracks")) itemRows(false, open)
    // Accessories (2026-12-22, 2.3.1: "a section after Tracks named Accessories. It works just like tracks with a light
    // red color"). Each is a track in all but its row, its device list and its tiles' colour.
    groupRow("accessories", "Accessories", countOf(accessoryList().size(), "accessory", "accessories"))
    if (groupOpen("accessories")) itemRows(true, open)

    List sensorsHere = sensorList()
    groupRow("sensors", "Sensors", sensorsHere.size() == 1 ? "1 sensor" : "${sensorsHere.size()} sensors")
    if (groupOpen("sensors")) {
    // A set of devices of their own, by the owner's choice (2026-12-15), below the tracks and above the dashboards.
    // Relays are listed as well, as a relay can be wired to report a train as a contact does. Sensors only report, so
    // the lists need not be locked during a run as the devices' list is.
    section("<b>Contact Sensors and Relays</b>") {
      input(name: "allSensors", type: "capability.contactSensor", title: "Every Contact Sensor the Trains Use",
            description: "Closing is what triggers a sensor", multiple: true, required: false, submitOnChange: true)
      input(name: "allSensorRelays", type: "capability.switch", title: "Every Relay Used as a Sensor",
            description: "Turning on is what triggers a relay", multiple: true, required: false, submitOnChange: true)
    }

    // Laid out as the tracks are, one open at a time (2026-12-15).
    int openOne = openSensor()
    section("<b>Sensors</b>") {
      // A colour of their own (2026-12-17), the tracks' until one is chosen.
      paragraph colourPicker("sensors")
      if (atomicState.sensorColour) input(name: "defaultSensorColour", type: "button", title: "Back to the tracks' colour")
      if (!sensorsHere) paragraph "No sensors yet."
      sensorsHere.each { c ->
        paragraph sensorStatus(c)
        if (c != openOne) input(name: "sedit${c}".toString(), type: "button", title: "Edit ${sensorTitle(c)}")
      }
    }
    if (openOne > 0) sensorSections(openOne)
    section {
      Integer unfinishedSensor = sensorsHere.find { !sensorComplete(it) }
      if (unfinishedSensor != null) {
        paragraph "To add another sensor, first finish sensor #${unfinishedSensor}: ${sensorMissing(unfinishedSensor)}."
      } else if (roomForMore()) {
        input(name: "sadd", type: "button", title: "Add a sensor")
      } else {
        paragraph "The app holds ${mostInAll()} tracks and sensors in all, and they are all in use."
      }
      if (sensorsHere) {
        if (atomicState.confirmSensorRemoveAll) {
          paragraph "<b>Remove all ${sensorsHere.size()} sensors?</b> Their settings and virtual devices are deleted, and " +
                    "their tiles taken off every dashboard. A run a sensor has started still ends on time. This cannot be undone."
          input(name: "sconfirmAll", type: "button", title: "Yes, remove every sensor")
          input(name: "skeepAll", type: "button", title: "No, keep them")
        } else {
          input(name: "sremoveAll", type: "button", title: "Remove all sensors")
        }
      }
    }
    }
    groupRow("map", "Layout Map", "")
    if (groupOpen("map")) mapPageSection()
    groupRow("other", "Everything Else", "dashboards, safety, logging")
    if (groupOpen("other")) {
    dashboardSection(tilesReady)
    // The owner's (2026-12-15), for starting again from nothing.
    section("<b>Delete everything</b>") {
      if (atomicState.confirmEverything) {
        paragraph "<b>Delete everything?</b> Every track is turned off. All tracks and sensors, with their settings, are " +
                  "deleted, and so is every virtual device of this app, the master switch included. Their tiles are taken " +
                  "off every dashboard. A new master switch, off, is made when you next click Save or Done. This cannot be undone."
        input(name: "confirmEverything", type: "button", title: "Yes, delete everything")
        input(name: "keepEverything", type: "button", title: "No, keep it all")
      } else {
        input(name: "removeEverything", type: "button", title: "Delete all tracks, sensors, virtual devices and tiles")
      }
    }
    section("<b>Safety</b>") {
      // Minutes beside the hours (2026-12-21). It is the master's limit too: its tile counts it down, and at zero the
      // master turns off.
      paragraph "<b>Longest any track may stay on without a break</b>. Also applies to a run time of 0 (continuous), but " +
                "not to a perpetual track. The master switch turns off once it has been on this long, and its tile counts it down."
      input(name: "maxHours", type: "number", title: "Hours (0 to 168)",
            defaultValue: 12, range: "0..168", required: true, width: 3)
      input(name: "maxMinutes", type: "number", title: "Minutes (0 to 59)",
            defaultValue: 0, range: "0..59", required: false, width: 3)
    }
    section("<b>Logging</b>") {
      input(name: "logEnable", type: "bool", title: "Debug logging (turns itself off after 30 minutes)",
            defaultValue: false)
    }
    }
    saveSection("saveBottom")
    section {
      paragraph "Model Train Controller version ${appVersion()}"
    }
  }
}

private String countOf(int count, String one, String many) {
  return count + " " + (count == 1 ? one : many)
}

// The Tracks & Devices row, or the Accessories row (2026-12-22): the same list, laid out the same way, of its own kind.
private void itemRows(boolean accessories, int open) {
  List items = accessories ? accessoryList() : plainTracks()
  String one = accessories ? "accessory" : "track"
  String many = accessories ? "accessories" : "tracks"
  String listName = accessories ? "allAccessoryDevices" : "allDevices"
  section(accessories ? "<b>Accessory Outlets, Switches, Dimmers and Relays</b>" :
                        "<b>Outlets, Switches, Motor Controllers, Dimmers and Relays</b>") {
    // The app cannot turn off a device that is no longer selected, so the lists are locked while one runs.
    if (items.any { phase(it) == "running" }) {
      paragraph "In use: ${deviceNames(listed(listName))}. Turn the master switch off to change this list."
    } else if (accessories) {
      input(name: listName, type: "capability.switch",
            title: "Every Outlet, Switch, Dimmer and Relay the Accessories Use",
            description: "Choose them all here, then give each accessory its own below",
            multiple: true, required: false, submitOnChange: true)
    } else {
      input(name: listName, type: "capability.switch",
            title: "Every Outlet, Switch, Motor Controller, Dimmer and Relay the Trains Use",
            description: "Choose them all here, then give each track its own below",
            multiple: true, required: true, submitOnChange: true)
    }
  }

  section(accessories ? "<b>Accessories</b>" : "<b>Tracks & Devices</b>") {
    paragraph colourPicker(accessories ? "accessories" : "tracks")
    if (accessories && atomicState.accessoryColour) {
      input(name: "defaultAccessoryColour", type: "button", title: "Back to the standard light red")
    }
    if (!accessories && atomicState.trackColour) input(name: "defaultColour", type: "button", title: "Back to the standard blue")
    if (!items) paragraph "No ${many} yet."
  }
  // Each one's settings open right under its own line, where Edit was (2026-12-18: below the whole list they could
  // be missed, "I click Edit Track 3 and nothing is displayed").
  items.each { n ->
    section {
      paragraph statusLine(n)
      if (n != open) input(name: "edit${n}".toString(), type: "button", title: "Edit ${trackName(n)}")
    }
    if (n == open) openTrackSections(n)
  }
  section {
    // Under the list, not below the open one (2026-12-18: the owner could not find a way to add a fourth).
    Integer unfinished = items.find { !trackComplete(it) }
    if (unfinished != null) {
      paragraph "To add another ${one}, first finish ${trackName(unfinished)}: ${whatIsMissing(unfinished)}."
    } else if (roomForMore()) {
      input(name: accessories ? "aadd" : "add", type: "button", title: "Add another ${one}")
    } else {
      paragraph "The app holds ${mostInAll()} tracks, accessories and sensors in all, and they are all in use."
    }
  }

  section {
    paragraph "Click <b>Save</b> to save and stay here, or <b>Done</b> to save and close. A new ${one} gets its virtual " +
              "switch, and can run, only after that."
    // Asked for after a test install left a second set of virtual devices (2026-12-15). Two clicks, as it cannot be undone.
    if (items.any { setting(it, "name") || trackSwitch(it) }) {
      String asked = accessories ? "removeAllAccessories" : "removeAllTracks"
      boolean confirming = (accessories ? atomicState.confirmRemoveAllAccessories : atomicState.confirmRemoveAll) == true
      if (confirming) {
        paragraph "<b>Remove all ${items.size()} ${many}?</b> Every one is turned off, and its settings and virtual " +
                  "device are deleted, and its tiles taken off every dashboard. Sensors that control one will need a " +
                  "new one. This cannot be undone."
        input(name: accessories ? "confirmAllAccessories" : "confirmAllTracks", type: "button", title: "Yes, remove every ${one}")
        input(name: accessories ? "keepAllAccessories" : "keepAllTracks", type: "button", title: "No, keep them")
      } else {
        input(name: asked, type: "button", title: "Remove all ${many}")
      }
    }
  }
}

// One row of the page: a button that opens or closes it, ▸ closed and ▾ open, with a word on what is in it.
private void groupRow(String group, String title, String summary) {
  section {
    input(name: "group_" + group, type: "button",
          title: (groupOpen(group) ? "\u25BE " : "\u25B8 ") + title + (summary ? " (" + summary + ")" : ""))
  }
}

// Never opened yet, the tracks' row is open, as it is each time the app is opened.
private boolean groupOpen(String group) {
  List open = atomicState.openGroups == null ? ["tracks"] : atomicState.openGroups as List
  return open.contains(group)
}

// Hubitat draws Done itself and it cannot be renamed, so Save is a button of the page's own that does what Done does
// and stays on the page; Done is then Save and Close (2026-12-15). At the top and the foot, so it is never far away.
private void saveSection(String name) {
  section {
    if (app.getInstallationState() == "COMPLETE") {
      input(name: name, type: "button", title: "Save")
      if (atomicState.savedAt) paragraph "Saved ${new Date(atomicState.savedAt as Long).format('h:mm:ss a', location.timeZone)}"
    } else {
      paragraph "Click <b>Done</b> the first time, to install the app. After that, <b>Save</b> saves and stays here."
    }
  }
}

private void dashboardSection(boolean tilesReady) {
  section("<b>Dashboards</b>") {
    if (!tilesReady) {
      paragraph "<b>The countdown tiles need OAuth.</b> On the hub open Apps Code, then Model Train Controller, " +
                "choose OAuth, then Enable OAuth in App, and Update. Then open this page again and click Save or Done."
    }
    Map found = dashboardsOnHub()
    if (found == null) {
      paragraph "The hub's dashboards could not be read, so none can be chosen just now. Logs has the reason."
    } else {
      input(name: "dashboards", type: "enum", title: "Dashboards to run the trains from",
            description: "The master switch and the tracks' virtual devices are added to each, with their tiles",
            options: found + [(newDashboard()): "+ Add a new dashboard"], multiple: true, required: false,
            submitOnChange: true)
      if (chosenDashboards().contains(newDashboard())) {
        input(name: "newDashboardName", type: "text", title: "Name of the new dashboard", required: true)
      }
      // The app does not put back a tile the owner deleted. This is how to ask it to (2026-12-15; titled Add Tiles to the
      // Dashboard 2026-12-21, the owner's words).
      if (chosenDashboards() || settings.layoutMap) {
        input(name: "putTilesBack", type: "button", title: "Add Tiles to the Dashboard")
      }
      // A page for each, as the hub's own dashboards have no drag and drop (2027-01-01, 2.4.18).
      if (atomicState.accessToken) {
        (chosenDashboards() - newDashboard()).findAll { found[it] }.each { id ->
          paragraph "<a href='/apps/api/" + app.id + "/arrange/" + id + "?access_token=" + atomicState.accessToken +
                    "' target='_blank'><b>Arrange Tiles on " + found[id].toString().replace("&", "&amp;").replace("<", "&lt;") + "</b></a>: drag them where you want them."
        }
      }
      // The owner's request (2027-01-01): a button, the kinds of tile to tick, and a second button that does it.
      if (chosenDashboards()) {
        if (atomicState.confirmDeleteTiles) {
          paragraph "<b>Delete which tiles?</b> They are taken off the dashboards ticked above. The tracks, accessories, " +
                    "sensors and Shellys themselves, and the master switch's tile, stay. Add Tiles to the Dashboard puts them back."
          input(name: "deleteTileTypes", type: "enum", title: "Tiles to delete", options: tileTypes(), multiple: true,
                required: false, submitOnChange: true)
          if (chosenTileTypes()) input(name: "confirmDeleteTiles", type: "button", title: "Yes, delete these tiles")
          input(name: "keepTiles", type: "button", title: "Cancel")
        } else {
          input(name: "deleteTiles", type: "button", title: "Delete Tiles")
        }
      }
      paragraph "Dashboards are updated when you click Save or Done. Other tiles already on them are not changed or removed. " +
                "These are the original Hubitat Dashboards, not Easy Dashboards."
    }
    (atomicState.dashboardResults ?: []).each { paragraph it }
  }
}

// A fault in one track's settings is said on the page, rather than leaving it blank with no reason (2026-12-18).
private void openTrackSections(int n) {
  try {
    trackSections(n)
  } catch (Exception e) {
    log.error "The settings of track ${n} could not be shown: ${e}"
    section {
      paragraph "<b>Track ${n}'s settings could not all be shown:</b> ${e.message}. Logs has the details."
    }
  }
}

private void trackSections(int n) {
  section(isAccessory(n) ? "<b>Accessory #${n}</b>" : "<b>Track or Device #${n}</b>") {
    input(name: key(n, "name"), type: "text", title: isAccessory(n) ? "Accessory name" : "Track name", required: true,
          submitOnChange: true)
    // Locked during a run, as it decides how the running device is turned off.
    if (phase(n) == "running") {
      paragraph "Control Type: <b>${controlType(n)}</b>. Stop the track to change it."
    } else {
      input(name: key(n, "controlType"), type: "enum", title: "Control Type",
            description: "Outlet, Switch and Relay turn on and off; Motor Controller and Dimmer can also be set to a level",
            options: controlTypes(), defaultValue: controlType(n), required: true, submitOnChange: true)
    }
    String kind = "Outlet, Switch, Motor Controller, Dimmer or Relay"
    Map free = freeDevices(n)
    if (phase(n) == "running") {
      paragraph "Running now: ${deviceNames(devices(n))}. Stop the track to change its devices."
      input(name: "stop${n}".toString(), type: "button", title: "Stop this track")
    } else if (free) {
      // One device to a track (2026-12-15). A track saved with several keeps them all until one is chosen here.
      input(name: key(n, "devices"), type: "enum",
            title: (kind + " for this " + (isAccessory(n) ? "accessory" : "track")).toString(),
            description: "Devices already used by another track or accessory are not listed",
            options: free, multiple: false, required: true, submitOnChange: true)
      if (deviceIds(n).size() > 1) {
        paragraph "<b>This track has ${deviceIds(n).size()} devices: ${deviceNames(devices(n))}.</b> A track now has " +
                  "only one. Choose the one to keep above; the others will then be free for other tracks."
      }
    } else {
      paragraph "<b>No ${kind} is free for this track.</b> Add one to the lists at the top of the page."
    }
    channelInput(n)
    if (sharedWith(n)) {
      paragraph "<b>Not allowed:</b> a device here is also used by ${sharedWith(n).join(', ')}. " +
                "Neither track will run until only one of them has it, or each has a channel of its own."
    }

    trackControls(n)

    input(name: "close${n}".toString(), type: "button", title: "Close track ${n}")
    if (atomicState.confirmRemove == n) {
      paragraph "Remove ${trackName(n)}? This stops it and deletes its settings and its virtual switch."
      input(name: "confirm${n}".toString(), type: "button", title: "Yes, remove it")
      input(name: "keep${n}".toString(), type: "button", title: "No, keep it")
    } else {
      input(name: "remove${n}".toString(), type: "button", title: "Remove track ${n}")
    }
  }
}

// Levels and timing, for a track that turns its device on and off.
private void trackControls(int n) {
  if (hasLevels(n) && devices(n).any { !hasLevel(it) }) {
    paragraph "These can only be turned on and off, so they have no level: " +
              "${deviceNames(devices(n).findAll { !hasLevel(it) })}."
  }
  devices(n).findAll { usesLevel(n, it) }.each { device ->
    input(name: levelKey(n, device), type: "number", title: "Level for ${device.displayName} (0 to 100%)",
          description: "The level it is turned on at; 0 keeps it off",
          defaultValue: 100, range: "0..100", required: true)
  }
  if (devices(n)) {
    paragraph "Virtual device: <b>${virtualName(n)}</b>. On a dashboard, use the template " +
              "<b>${hasLevels(n) ? 'Dimmer' : 'Switch'}</b>, or <b>Attribute</b> with the attribute " +
              "<b>tile</b> for the switch with a countdown."
  }

  input(name: key(n, "perpetual"), type: "bool",
        title: "Perpetual: start at once and run whenever the master switch is on, with no delays",
        defaultValue: false, submitOnChange: true)
  if (perpetual(n)) {
    if (!settings.masterTimes) {
      paragraph "The master switch has no end time, so this track runs until somebody turns it or the master off."
    }
  } else {
    timingInputs(n)
  }
}

// Everything a perpetual track has no use for.
// Minutes and seconds side by side, as a sensor's are (2026-12-18: "I want tracks to have minutes & seconds for their
// times"). The minutes keep their old names and limits, so a track saved before keeps its times.
private void timingInputs(int n) {
  input(name: key(n, "state"), type: "enum", title: "State", options: ["On", "Off"], defaultValue: "On",
        multiple: false, required: true)
  paragraph "<b>On</b>: starts with the master switch or its schedule, and follows the times below. <b>Off</b>: stays off " +
            "until a sensor or somebody turns it on, and never cycles; the Start Delay, Run time and Delay time are not " +
            "used. Turned on by hand, it stays on until it is turned off, its schedule or the master ends, or it reaches " +
            "the longest time a track may stay on."
  paragraph "<b>Start Delay</b>: how long after the master or the schedule starts this track before it turns on; 0 is at once"
  input(name: key(n, "startDelayMinutes"), type: "number", title: "Minutes (0 to 1440)",
        defaultValue: unsetStartDelay(n), range: "0..1440", required: true, width: 3)
  input(name: key(n, "startDelaySeconds"), type: "number", title: "Seconds (0 to 59)",
        defaultValue: 0, range: "0..59", required: false, width: 3)
  paragraph "<b>Run time</b>: how long it stays on; 0 is run continuously"
  input(name: key(n, "runMinutes"), type: "number", title: "Minutes (0 to 10080)",
        defaultValue: 0, range: "0..10080", required: true, width: 3)
  input(name: key(n, "runSeconds"), type: "number", title: "Seconds (0 to 59)",
        defaultValue: 0, range: "0..59", required: false, width: 3)
  paragraph "<b>Delay time</b>: how long it is off before running again; 0 is run once, then stay off"
  input(name: key(n, "restMinutes"), type: "number", title: "Minutes (0 to 10080)",
        defaultValue: 0, range: "0..10080", required: true, width: 3)
  input(name: key(n, "restSeconds"), type: "number", title: "Seconds (0 to 59)",
        defaultValue: 0, range: "0..59", required: false, width: 3)

  input(name: key(n, "scheduleEnable"), type: "bool", title: "Run this track on a schedule",
        defaultValue: false, submitOnChange: true)
  if (hasSchedule(n)) {
    boundaryInputs(n, "start", "Begin at")
    boundaryInputs(n, "end", "End at")
    input(name: key(n, "days"), type: "enum", title: "Only on these days (none = every day)",
          options: dayNames(), multiple: true)
    paragraph "The master switch must be on for the schedule to run. " +
              "An end earlier than the beginning means the next day."
  }
}

private void boundaryInputs(int n, String which, String title) {
  input(name: key(n, which + "Type"), type: "enum", title: title,
        options: ["time": "A set time", "sunset": "Sunset", "sunrise": "Sunrise"],
        defaultValue: "time", required: true, submitOnChange: true)
  if (boundaryType(n, which) == "time") {
    input(name: key(n, which + "Time"), type: "time", title: "Time", required: true, submitOnChange: true)
  } else {
    input(name: key(n, which + "Offset"), type: "number", title: "Minutes after (use a minus sign for before)",
          defaultValue: 0, range: "-720..720")
  }
}

// Every button but Add carries its track's number: edit3, stop3, remove3.
def appButtonHandler(String button) {
  atomicState.buttonAt = now()
  // Any other button calls off a removal of everything that was waiting to be confirmed.
  atomicState.confirmRemoveAll = button == "removeAllTracks"
  atomicState.confirmRemoveAllAccessories = button == "removeAllAccessories"
  atomicState.confirmEverything = button == "removeEverything"
  if (button != "sremoveAll") atomicState.confirmSensorRemoveAll = false
  atomicState.confirmDeleteTiles = button == "deleteTiles"
  if (button == "confirmDeleteTiles") {
    atomicState.tileTypesToDelete = chosenTileTypes()
    app.removeSetting("deleteTileTypes")
    atomicState.dashboardResults = ["Deleting the tiles. Open this page again in a minute to see how it went."]
    runIn(1, "deleteTiles")
    return
  }
  if (button in ["deleteTiles", "keepTiles"]) {
    // Nothing is ticked beforehand, whatever was left ticked the last time.
    app.removeSetting("deleteTileTypes")
    return
  }
  if (button.startsWith("group_")) {
    String group = button.substring(6)
    List open = atomicState.openGroups == null ? ["tracks"] : (atomicState.openGroups as List).collect { it }
    if (open.contains(group)) open.remove(group)
    else open << group
    atomicState.openGroups = open
    return
  }
  if (button == "confirmAllTracks") {
    removeAllTracks(false)
    return
  }
  if (button == "confirmAllAccessories") {
    removeAllTracks(true)
    return
  }
  if (button == "confirmEverything") {
    removeEverything()
    return
  }
  if (button in ["removeAllTracks", "keepAllTracks", "removeAllAccessories", "keepAllAccessories", "removeEverything",
                 "keepEverything"]) return
  if (button == "defaultAccessoryColour") {
    setTileColour("accessories", null)
    return
  }
  if (button == "defaultColour") {
    setTileColour("tracks", null)
    return
  }
  if (button == "defaultSensorColour") {
    setTileColour("sensors", null)
    return
  }
  if (button == "putTilesBack") {
    // Forgetting what was put on them makes the next update add whatever is missing. Nothing already there is doubled.
    atomicState.dashboardTiles = [:]
    atomicState.dashboardResults = ["Putting the tiles back. Open this page again in a minute to see how it went."]
    runIn(3, "updateDashboards")
    return
  }
  // The page's values are saved before a button is handled, so this is Done without leaving.
  if (button in ["saveTop", "saveBottom"]) {
    // Saving closes what is open, as Done should. Save keeps the page as it was, so the open track and sensor stay open.
    def openNow = atomicState.openTrack
    def openSensorNow = atomicState.openSensor
    updated()
    if (trackList().contains(openNow as Integer)) atomicState.openTrack = openNow
    if (sensorList().contains(openSensorNow as Integer)) atomicState.openSensor = openSensorNow
    atomicState.savedAt = now()
    return
  }
  if (button == "add" || button == "aadd") {
    addTrack(button == "aadd")
    return
  }
  if (button.startsWith("s") && !button.startsWith("stop")) {
    sensorButton(button)
    return
  }
  String action = button.replaceAll("[0-9]", "")
  int n = button.replaceAll("[^0-9]", "") as Integer
  if (!trackList().contains(n)) return

  atomicState.confirmRemove = action == "remove" ? n : 0
  switch (action) {
    case "edit":
      atomicState.openTrack = n
      debug "Edit clicked for track ${n}"
      break
    case "close":
      atomicState.openTrack = 0
      break
    case "stop":
      stopTrack(n, "stopped from the app's page")
      break
    case "confirm":
      removeTrack(n)
      break
  }
}

// --- The list of tracks ---------------------------------------------------------------------------------------

// Tracks and sensors together, fixed here (2026-12-15: "Set the maximum for both combined to 200 in the app code").
// It replaced a maximum set on the page; the page now only lists the numbers in use.
private int mostInAll() {
  return 200
}

private boolean roomForMore() {
  return trackList().size() + sensorList().size() < mostInAll()
}

// The numbers in use, lowest first. A new app starts with track 1, waiting to be filled in.
private List trackList() {
  return (atomicState.tracks ?: [1]).collect { it as Integer }.sort()
}

// The accessories are tracks, numbered with them, listed here as well (2026-12-22).
private List accessoryList() {
  List all = trackList()
  return (atomicState.accessories ?: []).collect { it as Integer }.findAll { all.contains(it) }.sort()
}

private boolean isAccessory(int n) {
  return accessoryList().contains(n)
}

private List plainTracks() {
  List accessories = accessoryList()
  return trackList().findAll { !accessories.contains(it) }
}

private int openTrack() {
  // Nothing opened or closed yet: show track 1, so a new app starts on its settings.
  int open = atomicState.openTrack == null ? 1 : atomicState.openTrack as Integer
  return trackList().contains(open) ? open : 0
}

// An unfinished one of the same kind holds up only its own kind (2026-12-22).
private void addTrack(boolean accessory) {
  List tracks = trackList()
  if (!roomForMore() || (accessory ? accessoryList() : plainTracks()).any { !trackComplete(it) }) return
  // The lowest free number, so one left by a removed track is used again.
  Integer n = (1..mostInAll()).find { !tracks.contains(it) }
  atomicState.tracks = tracks + [n]
  if (accessory) atomicState.accessories = accessoryList() + [n]
  atomicState.openTrack = n
}

// Each on its own, so one that fails is still turned off and the rest are removed (2026-12-15). The tracks or the
// accessories (2026-12-22), never both.
private void removeAllTracks(boolean accessories) {
  List items = accessories ? accessoryList() : plainTracks()
  items.each { n ->
    try {
      removeTrack(n)
    } catch (Exception e) {
      log.error "Could not remove ${trackName(n)}: ${e.message}"
    }
  }
  atomicState.confirmRemove = 0
  log.info "All ${items.size()} ${accessories ? 'accessories' : 'tracks'} removed"
}

private void removeAllSensors() {
  List all = sensorList()
  all.each { c ->
    try {
      removeSensor(c)
    } catch (Exception e) {
      log.error "Could not remove ${sensorTitle(c)}: ${e.message}"
    }
  }
  atomicState.confirmSensorRemove = 0
  log.info "All ${all.size()} sensors removed"
}

// The tracks go first, so every one is off before anything else is touched. Then whatever virtual device is left: the
// master, and any a failed removal or an earlier version left behind (2026-12-15).
private void removeEverything() {
  // First, while it is still known which devices are the tracks'.
  masterDevicesOffNow()
  removeAllTracks(false)
  removeAllTracks(true)
  removeAllSensors()
  List left = getChildDevices()
  queueTileRemoval(left.collect { it.id.toString() })
  left.each { device ->
    try {
      deleteChildDevice(device.deviceNetworkId)
      log.info "Deleted ${device.displayName}"
    } catch (Exception e) {
      log.error "Could not delete ${device.displayName}: ${e.message}"
    }
  }
  // So the next master is named from the page, not from the one just deleted.
  atomicState.masterLabel = null
  // The map's device went with the rest. Its drawing is the owner's file, and stays.
  atomicState.mapSections = []
  mapItems().each { atomicState["mapStep" + it.id] = null }
  atomicState.mapItems = []
  app.updateSetting("layoutMap", [value: false, type: "bool"])
  log.info "Everything deleted. Click Save or Done to make a new master switch"
}

private void removeTrack(int n) {
  String name = trackName(n)
  // A track that was never saved has not touched its devices, so leave them as they are.
  if (trackSwitch(n) || phase(n) != "off") stopTrack(n, "track was removed")
  if (trackSwitch(n)) {
    queueTileRemoval([trackSwitch(n).id.toString()])
    deleteChildDevice(trackSwitchId(n))
  }

  // Cleared completely, or the next track to be given this number would start with this one's settings.
  ["name", "devices", "startStatus", "startDelayMinutes", "runMinutes", "restMinutes", "startDelaySeconds", "runSeconds",
   "restSeconds", "state", "scheduleEnable", "days",
   "perpetual", "controlType",
   "startType", "startTime", "startOffset", "endType", "endTime", "endOffset"].each { app.removeSetting(key(n, it)) }
  allDevices().each { device ->
    app.removeSetting(levelKey(n, device))
    save(n, "sentLevel" + device.id, null)
    save(n, "liveLevel" + device.id, null)
    save(n, "commandAt" + device.id, null)
  }
  ["phase", "phaseStarted", "windowOpen", "offRepeats", "label", "deviceNames", "wasPerpetual",
   "controlType", "sensorDelay", "sensorRun", "beforeSensor", "sensorFrom", "stoppedBy", "sensorFromDevice"].each { save(n, it, null) }

  // Its stretch of the map keeps its name, but not a link to whatever is given this number next (2026-12-29).
  if (mapSections().any { it.track?.toString() == n.toString() }) {
    atomicState.mapSections = mapSections().collect { it.track?.toString() == n.toString() ? it + [track: null] : it }
  }
  mapUnfollow { it == "t" + n }
  List left = trackList().findAll { it != n }
  atomicState.accessories = accessoryList().findAll { it != n }
  atomicState.tracks = left ?: [1]
  atomicState.openTrack = left ? 0 : 1
  log.info "${name}: removed"
}

private boolean trackComplete(int n) {
  return whatIsMissing(n) == ""
}

private String whatIsMissing(int n) {
  List missing = []
  if (!setting(n, "name")) missing << "a name"
  if (!devices(n)) missing << "an outlet, switch, motor controller, dimmer or relay"
  if (sharedWith(n)) missing << "a device that ${sharedWith(n).join(', ')} does not use"
  if (channel(n) == "White" && !whiteDevice(n)) missing << "the white channel's device"
  if (hasSchedule(n)) {
    if (boundaryType(n, "start") == "time" && !setting(n, "startTime")) missing << "a time to begin"
    if (boundaryType(n, "end") == "time" && !setting(n, "endTime")) missing << "a time to end"
  }
  return missing.join(", ")
}

// What track n may choose from, as id: name. The hub's own device picker cannot leave anything out, so the owner picks
// every device once and the tracks share them out from here (2026-12-14: "Do not allow them to be duplicated").
// A colour device such as the ZEN56 is the one exception (2026-12-20): it stays on offer while every track using it has
// a colour channel of its own and a channel is still free.
private Map freeDevices(int n) {
  List others = trackList().findAll { it != n }
  List whites = trackList().collect { whiteId(it) }.findAll { it }
  // A track is offered the tracks' list, an accessory the accessories' (2026-12-22).
  List pool = listed(isAccessory(n) ? "allAccessoryDevices" : "allDevices").collect { it.id.toString() }
  return allDevices().findAll { pool.contains(it.id.toString()) }.findAll { device ->
    List users = others.findAll { deviceIds(it).contains(device.id.toString()) }
    whites.contains(device.id.toString()) ? false : !users || (hasChannels(device) && users.every { channel(it) != "All" } && users.size() < channelNames().size())
  }.collectEntries { [(it.id.toString()): it.displayName] }
}

// The page never offers a device twice, but the app open in two browser windows could still save one twice. The tracks
// would then fight over it, each turning off what the other had turned on, so startRun refuses them both. Two tracks
// on different colour channels of one device do not fight: each sets only its own channel (2026-12-20).
private List sharedWith(int n) {
  List ids = deviceIds(n)
  return trackList().findAll { other ->
    other != n && devices(other).any { device ->
      ids.contains(device.id.toString()) &&
        !(usesChannel(n, device) && usesChannel(other, device) && channel(n) != channel(other))
    } || (whiteId(n) && (whiteId(n) == whiteId(other) || deviceIds(other).contains(whiteId(n))))
  }.collect { trackName(it) }
}

// --- Colour channels (2026-12-20) -------------------------------------------------------------------------------
// The owner's request: "add a ZEN56 as a device and specify which color channel it will control", one train to a
// channel, so up to three tracks share one dimmer. Hubitat gives an app no command for one channel, only setColor for
// the whole device, so every change sends the colour mixed from all the trains running on it, and the device goes off
// once none is.
// White is not part of a colour (2026-12-20, 2.2.68, "add white channel support too"). The hub makes a device of its own
// for the white channel, and a White track names it: the app sets that device's level, and keeps the colour device on at
// 1% while no colour train runs, as a Hubitat owner found the white device does nothing with it off.
// The hub's hue has 100 steps, so a channel meant to be at 0 can get up to about 2% of a running one's level, far too
// little to move a train. Setting the ZEN56's parameter 16 to 0 instead gives each channel a device of its own.

private List channelNames() {
  return rgbNames() + ["White"]
}

private List rgbNames() {
  return ["Red", "Green", "Blue"]
}

// The device the hub made for the colour device's white channel, chosen on a White track.
private whiteDevice(int n) {
  if (channel(n) != "White") return null
  String id = setting(n, "whiteDevice")?.toString()
  return id ? allDevices().find { it.id.toString() == id } : null
}

private String whiteId(int n) {
  return whiteDevice(n)?.id?.toString()
}

private boolean isWhite(int n, device) {
  return usesChannel(n, device) && channel(n) == "White"
}

private boolean hasChannels(device) {
  return device.hasCommand("setColor")
}

// "All" is the whole device, as before channels: on, off and level go to the device itself.
private String channel(int n) {
  String chosen = setting(n, "channel")
  return chosen in channelNames() ? chosen : "All"
}

private boolean usesChannel(int n, device) {
  return hasChannels(device) && channel(n) != "All"
}

// The tracks on a channel of this device.
private List channelTracks(device) {
  String id = device.id.toString()
  return trackList().findAll { usesChannel(it, device) && deviceIds(it).contains(id) }
}

// Offered only once the track has a colour device. A channel another track has is not offered, nor is the whole device
// while another track has any of it.
private void channelInput(int n) {
  def device = devices(n).find { hasChannels(it) }
  if (!device) return
  if (phase(n) == "running") {
    paragraph "Color channel: <b>${channel(n) == 'All' ? 'All channels' : channel(n)}</b>. Stop the track to change it."
    return
  }
  String id = device.id.toString()
  List users = trackList().findAll { it != n && deviceIds(it).contains(id) }
  List taken = users.collect { channel(it) }
  Map options = users ? [:] : ["All": "All channels (the whole device)"]
  channelNames().findAll { !taken.contains(it) || it == setting(n, "channel") }.each { options[it] = it }
  String first = users ? (options.keySet().find { it != "All" } ?: "Red") : "All"
  input(name: key(n, "channel"), type: "enum", title: "Color channel",
        description: "The channel of ${device.displayName} this train is wired to",
        options: options, defaultValue: first, required: true, submitOnChange: true)
  if (channel(n) == "White") {
    List taken2 = trackList().findAll { it != n }.collectMany { deviceIds(it) + [whiteId(it)] }.findAll { it }
    Map whites = allDevices().findAll { it.id.toString() != id && hasLevel(it) && !taken2.contains(it.id.toString()) }
                             .collectEntries { [(it.id.toString()): it.displayName] }
    input(name: key(n, "whiteDevice"), type: "enum", title: "White channel device",
          description: "The device the hub made for the white channel of ${device.displayName}",
          options: whites, required: true, submitOnChange: true)
  }
  paragraph "Up to four tracks can share ${device.displayName}, each on its own channel. White also needs the device " +
            "the hub makes for the white channel: add it to the list at the top of the page and choose it here."
}

private int channelLevel(int n, device) {
  return usesLevel(n, device) ? levelFor(n, device) : 100
}

// Each channel at the level of the train running on it, 0 for the rest.
private Map channelMix(device) {
  Map mix = ["Red": 0, "Green": 0, "Blue": 0]
  channelTracks(device).findAll { phase(it) == "running" && channel(it) != "White" }.each { t ->
    mix[channel(t)] = channelLevel(t, device)
  }
  return mix
}

// Called by send for whichever track changed. Every track on the device is marked as just commanded, so the report that
// follows is not taken for a hand on the switch by one of the others.
private void sendMix(device) {
  List tracks = channelTracks(device)
  tracks.each { t -> save(t, "commandAt" + device.id, now()) }
  Map mix = channelMix(device)
  Integer white = tracks.find { channel(it) == "White" }
  boolean whiteRuns = white != null && phase(white) == "running" && whiteDevice(white) != null
  if (mix.values().max() == 0 && !whiteRuns) {
    device.off()
  } else if (mix.values().max() == 0) {
    // On for the white channel's sake, with the least colour it will take.
    device.setColor([hue: 0, saturation: 0, level: 1])
  } else {
    Map hsv = toHsv(mix)
    debug "${device.displayName}: red ${mix.Red}%, green ${mix.Green}%, blue ${mix.Blue}% as ${hsv}"
    device.setColor(hsv)
  }
  // After the colour, as a colour command may set white to 0 with it. Off as well as on, every time.
  def w = white != null ? whiteDevice(white) : null
  if (w) {
    save(white, "commandAt" + w.id, now())
    if (whiteRuns) w.setLevel(channelLevel(white, device))
    else w.off()
  }
}

// Red, green and blue from 0 to 100 as the hub's hue and saturation from 0 to 100 and level.
private Map toHsv(Map mix) {
  double r = mix.Red, g = mix.Green, b = mix.Blue
  double top = Math.max(r, Math.max(g, b))
  double span = top - Math.min(r, Math.min(g, b))
  double degrees = 0
  if (span > 0) {
    if (top == r) degrees = 60 * ((g - b) / span)
    else if (top == g) degrees = 60 * ((b - r) / span + 2)
    else degrees = 60 * ((r - g) / span + 4)
  }
  if (degrees < 0) degrees += 360
  int hue = Math.round(degrees / 3.6) as int
  return [hue: hue >= 100 ? 0 : hue, saturation: Math.round(span / top * 100) as int, level: Math.round(top) as int]
}

// What the device says one channel is at, from 0 to 100.
private int reportedChannel(device, String name) {
  if (device.currentValue("switch") != "on") return 0
  double v = (device.currentValue("level") ?: 0) as double
  double s = ((device.currentValue("saturation") ?: 0) as double) / 100
  double h = ((device.currentValue("hue") ?: 0) as double) * 3.6
  double c = v * s
  double x = c * (1 - Math.abs((h / 60) % 2 - 1))
  List rgb = h < 60 ? [c, x, 0] : h < 120 ? [x, c, 0] : h < 180 ? [0, c, x] :
             h < 240 ? [0, x, c] : h < 300 ? [x, 0, c] : [c, 0, x]
  return Math.round(rgb[rgbNames().indexOf(name)] + v - c) as int
}

// For repeatOff: a channel that should be off and is not. With none of the device's trains running, any on is wrong; with
// some, only this channel's own level counts, allowing for the hue's rounding.
private boolean channelStillOn(int n, device) {
  if (isWhite(n, device)) return whiteDevice(n)?.currentValue("switch") == "on"
  if (device.currentValue("switch") != "on") return false
  if (channelMix(device).values().max() == 0) return true
  return reportedChannel(device, channel(n)) >= 10
}

// --- Lifecycle -------------------------------------------------------------------------------------------------

def installed() {
  log.info "Model Train Controller ${appVersion()} installed"
  initialize()
}

def updated() {
  log.info "Model Train Controller ${appVersion()} saved"
  unsubscribe()
  unschedule()
  initialize()
  eachTrack("resume") { n -> resumeAfterSave(n) }
}

def initialize() {
  followDeviceLists()
  // The hub's Virtual Switch has no attribute for a countdown, so the master moved to the tracks' driver (2026-12-21,
  // 2.2.71: "On the Master switch tile, put a countdown"). An older master is replaced once, on or off as it was; its
  // tile goes from every dashboard and the new one's is added. A rule that used the old master has to be pointed at the
  // new one: the owner chose this over a second master tile.
  Boolean wasOn = null
  // Looked up once and kept, as a track's is: straight after the delete the hub may still answer with the master that is
  // gone, and none would be made (2026-12-21, 2.2.72: 2.2.71 left the owner with no master and no tile).
  def master = masterSwitch()
  // Once only: a master that fell back to the hub's own switch is not deleted again by every Done.
  if (master && master.typeName != "Model Train Controller Track" && !atomicState.masterReplaced) {
    String oldId = master.id.toString()
    try {
      wasOn = master.currentValue("switch", true) == "on"
      deleteChildDevice(masterId())
      atomicState.masterReplaced = true
      queueTileRemoval([oldId])
      master = null
      log.warn "${masterName()}: replaced by one that shows a countdown. Point any rule that used it at the new one."
    } catch (Exception e) {
      // Kept as it is, with no countdown, rather than the save stopping here before the tracks are set up.
      log.error "${masterName()}: could not be replaced by one with a countdown: ${e.message}"
    }
  }
  if (!master) {
    def created = null
    try {
      created = addChildDevice("modelTrainController", "Model Train Controller Track", masterId(),
                               [name: masterName(), label: masterName(), isComponent: false])
    } catch (Exception e) {
      // The trains still need a master: the hub's own, with no countdown, until the driver is installed.
      log.error "${masterName()}: could not use the driver Model Train Controller Track, so it has no countdown: ${e.message}"
      created = addChildDevice("hubitat", "Virtual Switch", masterId(),
                               [name: masterName(), label: masterName(), isComponent: false])
    }
    // A new master starts off: adding the app must never be what starts a train. One replacing a master that was on
    // stays on, so the trains running are not stopped by a Done.
    created.sendEvent(name: "switch", value: wasOn ? "on" : "off")
    master = created
    log.info "Created the master switch, ${masterName()}"
  }
  // Only when the name here has changed, so a label given on the device's own page is not undone by every Done.
  String before = atomicState.masterLabel ?: masterName()
  String label = master.label
  if (before != masterName()) {
    label = masterName()
    master.setLabel(label)
  }
  atomicState.masterLabel = masterName()
  matchName(master, label)
  subscribe(master, "switch", "masterHandler")
  // unschedule() took the master's limit with it; a changed limit counts from when the master went on.
  if (masterIsOn()) {
    if (atomicState.masterOnAt == null) atomicState.masterOnAt = now()
    scheduleMasterLimit()
  } else {
    atomicState.masterOnAt = null
  }
  showMaster()
  atomicState.driverMissing = false
  eachTrack("set up") { n -> setUpTrack(n) }
  sensorList().each { c ->
    try {
      setUpSensor(c)
    } catch (Exception e) {
      log.error "Could not set up ${sensorTitle(c)}: ${e.message}"
    }
  }
  // Only for show, so nothing about it may stop the trains being set up (2026-12-29).
  try {
    setUpMap()
  } catch (Exception e) {
    log.error "Could not set up the layout map: ${e.message}"
  }
  try {
    setUpMapItems()
  } catch (Exception e) {
    log.error "Could not set up the layout map's virtual switches: ${e.message}"
  }
  // The page opens on the lists next time, every track and sensor closed (2026-12-16: "When the app opens from the app
  // menu I want all tracks and sensors closed"). One still to finish says so in its line of the list.
  atomicState.openSensor = 0
  atomicState.openTrack = 0
  atomicState.confirmRemove = 0

  // On the minute, so a track scheduled for 7:00 starts at 7:00 and not at some second in the minute after it.
  schedule("0 * * * * ?", "everyMinute")
  // The minute check turns the master off at its end time. This is the second timer behind that off.
  Long end = momentOn("masterEndTime", 0)
  if (end != null) {
    Calendar calendar = Calendar.getInstance(location.timeZone)
    calendar.setTimeInMillis(end)
    schedule("20 ${calendar.get(Calendar.MINUTE)} ${calendar.get(Calendar.HOUR_OF_DAY)} * * ?".toString(), "masterEndAgain")
  }
  if (settings.logEnable) runIn(1800, "logsOff")

  showShellyTiles()
  allDevices().findAll { it.hasCommand("setShellyMessage") }.each { device -> subscribe(device, "statusTile", "shellyTileAsked") }

  // Left until the save is over: it talks to the hub's own pages, and must not hold up or fail the trains.
  if (chosenDashboards() || settings.layoutMap) {
    atomicState.dashboardResults = ["Updating the dashboards. Open this page again in a minute to see how it went."]
    runIn(3, "updateDashboards")
  } else {
    atomicState.dashboardResults = []
    // With none ticked, updateDashboards does not run, and so cannot forget what it put on the ones just unticked
    // (2026-12-15: toggling the only dashboard off and on did not bring a deleted tile back).
    atomicState.dashboardTiles = [:]
  }
}

def uninstalled() {
  eachTrack("shut down") { n -> if (trackSwitch(n) || phase(n) != "off") stopTrack(n, "Model Train Controller was removed") }
  masterDevicesOffNow()
  getChildDevices().each { device -> deleteChildDevice(device.deviceNetworkId) }
}

// The hub gives a device a name and a label, and the owner wants the two alike (2026-12-14). The label is the one that is
// followed, as it is the one people edit. Only a name, so failing to set it must not stop the track being set up.
private void matchName(device, String label) {
  if (!label || device.name == label) return
  try {
    device.setName(label)
  } catch (Exception e) {
    log.warn "Could not change the device name of ${label}: ${e.message}"
  }
}

private void setUpTrack(int n) {
  // Looked up once and kept: straight after a delete the hub may still answer with the device that is gone, and the
  // track would then be left without one (2026-12-14, "I only have one virtual switch created").
  def track = trackSwitch(n)
  // An early version used the hub's own Virtual Switch, which has no tile, and a contact sensor track has a driver of its
  // own (2026-12-15), so a track whose Control Type has changed to or from it needs a new device.
  if (track && trackComplete(n) && (!track.hasAttribute("tile") || track.typeName != "Model Train Controller Track")) {
    log.warn "${trackName(n)}: its virtual device is being replaced. Add it to your dashboards again."
    deleteChildDevice(trackSwitchId(n))
    track = null
  }
  if (!track) {
    if (!trackComplete(n)) {
      log.warn "${trackName(n)}: not set up yet, it still needs ${whatIsMissing(n)}"
      return
    }
    try {
      track = addChildDevice("modelTrainController", "Model Train Controller Track", trackSwitchId(n),
                             [name: virtualName(n), label: virtualName(n), isComponent: false])
    } catch (Exception e) {
      atomicState.driverMissing = true
      log.error "${trackName(n)}: could not create its virtual device. Is the driver Model Train Controller Track installed " +
                "under Drivers Code? ${e.message}"
      return
    }
    log.info "${trackName(n)}: created its virtual device, ${virtualName(n)}"
  }
  // Settled now, before the label is saved, as controlType takes a track without a saved label for a new one.
  save(n, "controlType", controlType(n))
  // Follow a change of device or control type. This first left alone a label that no longer matched the last name
  // given, and so did nothing for the owner's existing devices when Outlet was added (2026-12-14). A name changed here
  // now always wins. A label edited on the device's own page lasts until then, as nothing changed means no rename.
  if (deviceIds(n)) {
    String before = saved(n, "label")
    String label = track.label
    // The earlier rule had already recorded names it did not give, so each track is put right once whatever the record.
    boolean caughtUp = saved(n, "labelCaughtUp") == true
    save(n, "labelCaughtUp", true)
    if ((before != virtualName(n) || !caughtUp) && label != virtualName(n)) {
      log.info "${trackName(n)}: renaming its virtual device from ${label} to ${virtualName(n)}"
      label = virtualName(n)
      track.setLabel(label)
    }
    save(n, "label", virtualName(n))
    matchName(track, label)
  }
  // Given a different device, its tiles go back on the dashboards even if they were deleted from them (2026-12-15).
  List hadIds = ((saved(n, "deviceNames") ?: [:]) as Map).keySet().collect { it.toString() }.sort()
  if (hadIds && hadIds != deviceIds(n).sort()) forgetTiles(track.id.toString())
  warnOfRemovedDevices(n)
  // What is on the page has now been saved, and takes over from anything set on a dashboard before it.
  devices(n).each { device -> save(n, "liveLevel" + device.id, null) }
  devices(n).each { device -> subscribe(device, "switch", "deviceHandler") }
  devices(n).findAll { it.hasCommand("setMasterSwitchState") }.each { device -> subscribe(device, "masterSwitch", "masterAsked") }
  if (whiteDevice(n)) subscribe(whiteDevice(n), "switch", "deviceHandler")
  showTrack(n)
}

// Clicking Done while a track is mid-run must not restart it: it carries on, timed by the settings as they are now.
private void resumeAfterSave(int n) {
  // Ticking the box is asking for the track to run. Only then, or one turned off by hand would start at every Done.
  boolean newlyPerpetual = perpetual(n) && !saved(n, "wasPerpetual")
  save(n, "wasPerpetual", perpetual(n))
  if (newlyPerpetual && phase(n) != "running" && masterIsOn() && trackSwitch(n) && !stoppedBySensor(n) && !heldBySensor(n)) {
    startRun(n, "now perpetual")
    return
  }

  stopIfNowStateOff(n)
  String current = phase(n)
  if (saved(n, "windowOpen")) armWindowEnd(n)
  if (current == "off") return

  if (!masterIsOn()) {
    shutDown(n, "master switch is off")
  } else if (!allowedNow(n)) {
    stopTrack(n, "outside its schedule")
  } else if (current == "resting" && restSeconds(n) == 0) {
    stopTrack(n, "no longer set to run again")
  } else {
    armPhaseTimer(n)
    if (current == "running") applyLevels(n)
    showTrack(n)
  }
}

// State changed to Off during the track's own cycle ends the cycle there (2026-12-18). Left alone, a run would lose its
// run time and go on to the longest run allowed. A sensor's delay or run has times of its own, and finishes.
private void stopIfNowStateOff(int n) {
  boolean newlyOff = stateOff(n) && !saved(n, "wasStateOff")
  if (stateOff(n) != (saved(n, "wasStateOff") == true)) save(n, "wasStateOff", stateOff(n))
  if (newlyOff && phase(n) != "off" && sensorRun(n) == null && saved(n, "sensorDelay") == null) {
    stopTrack(n, "its State is now Off")
  }
}

// A level changed on the page during a run takes effect on Done. One that reports off is left alone, unless it was the
// level of 0 that kept it off: somebody may have turned it off at the wall.
private void applyLevels(int n) {
  devices(n).findAll { usesLevel(n, it) }.each { device ->
    int wanted = levelFor(n, device)
    int before = (saved(n, "sentLevel" + device.id) ?: 0) as Integer
    boolean isOn = device.currentValue("switch") == "on"
    if (wanted != before && (isOn || before == 0)) send(n, device, "on")
  }
}

// The page locks the list during a run, but a run can begin while the page is open. Nothing here can turn off a
// device that has been deselected, so say so where the owner will see it.
private void warnOfRemovedDevices(int n) {
  Map before = saved(n, "deviceNames") ?: [:]
  List selected = deviceIds(n)
  if (phase(n) == "running") {
    before.each { id, name ->
      if (!selected.contains(id.toString())) {
        log.warn "${trackName(n)}: ${name} was removed while the track was running. Check that it is off."
      }
    }
  }
  save(n, "deviceNames", devices(n).collectEntries { [(it.id.toString()): it.displayName] })
}

// --- Events and timers ----------------------------------------------------------------------------------------

def masterHandler(evt) {
  log.info "Master switch turned ${evt.value}"
  // The master's own limit, the longest a track may stay on (2026-12-21), counts from here.
  if (evt.value == "on") {
    atomicState.masterOnAt = now()
    scheduleMasterLimit()
  } else {
    atomicState.masterOnAt = null
  }
  showMaster()
  // The master, off or on, is one of the two things that end a sensor's stop.
  eachTrack("release") { n -> save(n, "stoppedBy", null) }
  // A sensor's finished cycle belongs to the time the master was on: turned off or on, every sensor starts afresh.
  sensorList().each { c ->
    atomicState[sKey(c, "done")] = null
    atomicState[sKey(c, "held")] = null
    atomicState[sKey(c, "holding")] = null
  }
  // The master's other devices go on before the tracks and off after them, as one may be the tracks' power.
  if (evt.value == "on") {
    masterDevicesOn()
    eachTrack("start") { n -> masterTurnedOn(n) }
  } else {
    eachTrack("shut down") { n -> if (trackSwitch(n) || phase(n) != "off") shutDown(n, "master switch is off") }
    masterDevicesOffSoon()
  }
  // Even a track that did nothing may have a different time to show: with the master off, no schedule is coming.
  eachTrack("show") { n -> showTrack(n) }
  // Each sensor's virtual devices and tile: open with the master off, the device's own state with it on (2026-12-17).
  sensorList().each { c ->
    try {
      [1, 2].each { i -> showSensor(c, i) }
    } catch (Exception e) {
      log.error "${sensorTitle(c)}: could not show its state: ${e.message}"
    }
  }
}

// --- The master's other devices ---------------------------------------------------------------------------------
// Devices that are no track's, turned on and off with the master (2027-01-01: "I want the master switch to have a list of
// devices that would be controlled by it being turned on and off"). Turned by hand in between, they are left alone.

private List masterDevices() {
  Map taken = tracksDeviceIds()
  return masterListed().findAll { masterDeviceProblem(it, taken) == null }
}

// What is ticked, with what the app has just added: the setting may not show that until the next time the app runs, and a
// page already open can send back the list as it was before. One no longer in the app's own lists drops out here at once.
private List masterListed() {
  List ids = masterTicked() + ((atomicState.masterAdding ?: []) as List)
  return appDevices().findAll { ids.contains(it.id.toString()) }
}

private List masterTicked() {
  return [settings.masterList ?: []].flatten().findAll { it != null }.collect { it.toString() }
}

// Every device chosen for the tracks, the accessories and the sensors.
private List appDevices() {
  return (allDevices() + sensorDevices()).unique { it.id.toString() }
}

private List sensorDevices() {
  return listed("allSensors") + listed("allSensorRelays")
}

// A device chosen for a track, an accessory or a sensor is ticked in the master's list once, when it first appears
// (2027-01-01: "as I add devices add them to the master switch list automatically", "Add sensors too"). Unticked there, it
// stays so.
private void followDeviceLists() {
  try {
    List here = appDevices().collect { it.id.toString() }
    List ticked = masterTicked()
    List known = (atomicState.masterKnown ?: []) as List
    List fresh = here.findAll { !known.contains(it) }
    // Kept until the setting shows them, and asked for again until it does.
    List adding = (((atomicState.masterAdding ?: []) as List) + fresh).unique().findAll { here.contains(it) && !ticked.contains(it) }
    List wanted = ticked.findAll { here.contains(it) } + adding
    atomicState.masterKnown = here
    atomicState.masterAdding = adding
    if (wanted != ticked) app.updateSetting("masterList", [value: wanted, type: "enum"])
    // The list of 2.4.15.
    if (settings.masterDevices != null) app.removeSetting("masterDevices")
  } catch (Exception e) {
    log.error "Could not bring the master switch's list of devices up to date: ${e.message}"
  }
}

private void masterDevicesNotes() {
  Map taken = tracksDeviceIds()
  Map groups = masterListed().groupBy { masterDeviceProblem(it, taken) ?: "" }
  if (groups[""]) paragraph "<b>Turned on and off directly:</b> ${deviceNames(groups[''])}."
  if (groups.track) paragraph "<b>Through their track or accessory</b>, with its schedule, delays and run time, ticked here or not: ${deviceNames(groups.track)}."
  if (groups.sensor) paragraph "<b>Sensors</b>, which the app listens to only while the master switch is on: ${deviceNames(groups.sensor)}."
  List left = groups.findAll { !(it.key in ["", "track", "sensor"]) }.collectMany { why, list -> list.collect { it.displayName + " (" + why + ")" } }
  if (left) paragraph "<b>Not turned on or off:</b> ${left.join('; ')}."
  if (groups[""]) {
    paragraph "Those turned on directly go on just before the tracks start, and off 5 seconds after the tracks are turned " +
              "off. A change to this list takes effect the next time the master switch is turned on or off, so turn a device " +
              "off yourself if you untick it while it is on. If one of them powers the tracks' controller, give each track " +
              "a Start Delay long enough for the controller to start up."
  }
}

// Why a device on the list is not worked from it, or null when it is. A train's own device must never be: on with the
// master, it would run outside its track's schedule and run time. Nor a relay used as a sensor: turned on, it is a
// trigger, and every master on would start its train. The app's own devices would turn the master or a track.
private String masterDeviceProblem(device, Map taken) {
  String id = device.id.toString()
  if (getChildDevices().any { it.id.toString() == id }) return "made by this app"
  if (taken[id]) return taken[id]
  if (sensorDevices().any { it.id.toString() == id }) return "sensor"
  if (!device.hasCommand("on") || !device.hasCommand("off")) return "it has no On and Off"
  return null
}

// The tracks' devices, and the device each is an output of: turning a whole ZEN56 on would start all its trains.
private Map tracksDeviceIds() {
  Map ids = [:]
  List all = trackList().collectMany { n -> devices(n) + [whiteDevice(n)] }.findAll { it != null }
  all.each { device ->
    try {
      if (device.getParentDeviceId() != null) ids[device.getParentDeviceId().toString()] = "one of its outputs is a track's"
    } catch (Exception e) {
      debug "${device.displayName}: could not ask for its parent: ${e.message}"
    }
  }
  all.each { device -> ids[device.id.toString()] = "track" }
  return ids
}

// Nothing here may stop the tracks, so every failure ends here.
private void masterDevicesOn() {
  atomicState.masterOffWaiting = []
  try {
    masterDevices().each { device -> turnMasterDevice(device, "on") }
  } catch (Exception e) {
    log.error "Could not turn on the master switch's other devices: ${e.message}"
  }
}

// Five seconds later, so a power supply is not cut while the tracks' own offs are still on their way.
private void masterDevicesOffSoon() {
  try {
    atomicState.masterOffAt = now()
    atomicState.masterOffTries = 0
    atomicState.masterOffWaiting = masterDevices().collect { it.id.toString() }
    if (atomicState.masterOffWaiting) runIn(5, "masterDevicesOff")
  } catch (Exception e) {
    log.error "Could not set the master switch's other devices to turn off: ${e.message}"
  }
}

// Also asked every minute, which is the second timer behind this off and repeats one that got lost, up to five times. One
// seen off is let go, so a lamp turned on later with the master off stays on.
def masterDevicesOff() {
  List waiting = (atomicState.masterOffWaiting ?: []) as List
  if (!waiting || masterIsOn() || now() - ((atomicState.masterOffAt ?: 0) as Long) < 4000) return
  int tries = ((atomicState.masterOffTries ?: 0) as Integer) + 1
  List todo = masterDevices().findAll { waiting.contains(it.id.toString()) &&
                                        (tries == 1 || it.currentValue("switch") == "on") }
  atomicState.masterOffTries = tries
  atomicState.masterOffWaiting = tries < 5 ? todo.collect { it.id.toString() } : []
  if (tries == 5 && todo) log.warn "Still on after the master switch was turned off, check them: ${deviceNames(todo)}"
  todo.each { device -> turnMasterDevice(device, "off") }
}

private void turnMasterDevice(device, String to) {
  try {
    log.info "${masterName()}: turning ${to} ${device.displayName}"
    if (to == "on") device.on()
    else device.off()
  } catch (Exception e) {
    log.error "${masterName()}: could not turn ${to} ${device.displayName}: ${e.message}"
  }
}

// The app or its master is going, with no later moment to wait for. With the master already off, only those still due.
private void masterDevicesOffNow() {
  try {
    List waiting = (atomicState.masterOffWaiting ?: []) as List
    masterDevices().findAll { masterIsOn() || waiting.contains(it.id.toString()) }.each { turnMasterDevice(it, "off") }
    atomicState.masterOffWaiting = []
  } catch (Exception e) {
    log.error "Could not turn off the master switch's other devices: ${e.message}"
  }
}

// --- Turned on or off by hand ----------------------------------------------------------------------------------

// From the track's virtual device: a dashboard, a rule, a voice assistant.
// The master is on the tracks' driver too (2026-12-21), and its commands come here the same way.
void trackOn(String deviceId) {
  if (deviceId == masterId()) {
    setMaster("on", "turned on by hand")
    return
  }
  Integer n = trackOf(deviceId)
  if (n != null) turnOnByHand(n, "turned on by hand")
}

void trackOff(String deviceId) {
  if (deviceId == masterId()) {
    setMaster("off", "turned off by hand")
    return
  }
  Integer n = trackOf(deviceId)
  if (n != null) turnOffByHand(n, "turned off by hand")
}

void trackSetLevel(String deviceId, level) {
  // The master has no level. Zero is still a way of saying off.
  if (deviceId == masterId()) {
    if (withinPercent(level) == 0) setMaster("off", "level set to 0")
    return
  }
  Integer n = trackOf(deviceId)
  if (n == null) return
  int wanted = withinPercent(level)
  if (wanted == 0) {
    // Zero is a way of saying off. It is not kept, or the next on would do nothing.
    turnOffByHand(n, "level set to 0")
    return
  }
  setTrackLevel(n, wanted)
  if (phase(n) != "running") turnOnByHand(n, "level set by hand")
}

private Integer trackOf(String deviceId) {
  return trackList().find { trackSwitchId(it) == deviceId }
}

// On by hand starts the track's on cycle (2026-12-14): its run time, its delay time, and round again.
private void turnOnByHand(int n, String reason) {
  if (phase(n) == "running") return
  if (masterIsOn()) startRun(n, reason)
  else log.info "${trackName(n)}: cannot be turned on while the master switch is off"
}

// Off from a dashboard ends this run, not the cycle: the track waits out its delay time and goes on again, and the tile
// counts down to it (2026-12-14: "When a switch is off it should display the countdown to the next On cycle"). A second
// off, while it is waiting, calls off the run to come. Off at the outlet itself is different, see stopIfAllOff.
private void turnOffByHand(int n, String reason) {
  if (phase(n) == "running" && masterIsOn() && restSeconds(n) > 0 && allowedNow(n) && sensorRun(n) == null) rest(n, reason)
  else if (phase(n) != "off") stopTrack(n, reason)
}

// The outlet, switch or relay itself changed. If that disagrees with the phase it was not this app's doing: the app
// always changes the phase before it sends a command.
def deviceHandler(evt) {
  String id = evt.deviceId.toString()
  // A colour device can belong to several tracks, one to a channel (2026-12-20). Turned on or off by hand, it is every
  // one of them turned on or off.
  List tracks = trackList().findAll { deviceIds(it).contains(id) || whiteId(it) == id }
  // Asked of every track before any acts: the first one started sends the device a command, which would make the
  // report look like the app's own to the rest.
  Map commanded = tracks.collectEntries { n -> [(n): now() - ((saved(n, "commandAt" + id) ?: 0) as Long) < 10000] }
  tracks.each { n ->
    try {
      deviceChanged(n, id, evt.value as String, commanded[n] as boolean)
    } catch (Exception e) {
      log.error "${trackName(n)}: could not act on ${evt.displayName} turning ${evt.value}: ${e.message}"
    }
  }
}

private void deviceChanged(int n, String id, String value, boolean commanded) {
  if (!trackSwitch(n)) return
  def device = devices(n).find { it.id.toString() == id } ?: (whiteId(n) == id ? whiteDevice(n) : null)
  if (!device) return
  // An event can arrive after the device has changed again. Only how it is now counts.
  if (device.currentValue("switch", true) != value) return

  boolean running = phase(n) == "running"
  if (value == "on" && !running) {
    // A report that was slow to arrive looks just like a hand on the switch, and must not start a train. If the
    // device really is on, the minute check turns it off.
    if (commanded) return
    // Even when a sensor has stopped the track: the device's own page, or a hand at it, restarts it (2026-12-16).
    if (masterIsOn()) {
      startRun(n, "${device.displayName} was turned on by hand")
    } else {
      log.info "${trackName(n)}: ${device.displayName} was turned on by hand with the master switch off, turning it off"
      send(n, device, "off")
    }
  } else if (value == "off" && running) {
    // Here a late report only needs looking at again, as stopping is the safe mistake to make.
    if (commanded) runIn(15, "deviceOffAgain", [overwrite: false, data: [track: n]])
    else stopIfAllOff(n)
  }
}

def deviceOffAgain(Map data) {
  int n = data.track as Integer
  if (!trackList().contains(n) || phase(n) != "running") return
  if (!devices(n).any { justCommanded(n, it) }) stopIfAllOff(n)
}

// A track with several devices runs until the last of them is turned off. It then stays off, with no next run: whoever is
// standing at the outlet may have their hands on the layout.
private void stopIfAllOff(int n) {
  List expected = devices(n).findAll { !usesLevel(n, it) || levelFor(n, it) > 0 }
  if (!expected || expected.any { isOnNow(n, it) }) return
  stopTrack(n, "turned off by hand at the device")
}

// A White track's train is on only while both its colour device and its white device are (2026-12-20).
private boolean isOnNow(int n, device) {
  boolean on = device.currentValue("switch", true) == "on"
  return isWhite(n, device) ? on && whiteDevice(n)?.currentValue("switch", true) == "on" : on
}

private boolean justCommanded(int n, device) {
  return now() - ((saved(n, "commandAt" + device.id) ?: 0) as Long) < 10000
}

// --- Timers -----------------------------------------------------------------------------------------------------

// The second timer behind every off. Each track also has its own; if one of those is lost, this finds it.
def everyMinute() {
  // Turning the master on starts the tracks through its own event; checking them as well would start them twice.
  if (checkMasterTimes() == "on") return
  // The second timer behind the master's limit (2026-12-21), with the same half minute's grace the tracks have.
  Long limit = masterLimitAt()
  if (limit != null && now() > limit + 30000) {
    log.warn "${masterName()}: its limit's timer did not fire, so the minute check is turning it off"
    setMaster("off", "it has been on for the longest time a track may stay on")
  }
  showMaster()
  boolean masterOn = masterIsOn()
  eachTrack("check") { n ->
    checkTrack(n, masterOn)
    showTrack(n)
  }
  masterDevicesOff()
  showShellyTiles()
  addNewShellys()
}

// Turns the master at the moment a time passes, not for as long as it is between the two, so that turning it by hand
// holds until the next time comes. A time that passed while the hub was down is acted on when it is back, and if both
// did, the later one is.
private String checkMasterTimes() {
  long last = (atomicState.masterChecked ?: now()) as Long
  atomicState.masterChecked = now()
  Long start = lastMoment("masterStartTime")
  Long end = lastMoment("masterEndTime")
  boolean startDue = start != null && start > last
  boolean endDue = end != null && end > last
  if (endDue && (!startDue || end >= start)) return turnMaster("off")
  if (startDue) return turnMaster("on")
  return null
}

def masterEndAgain() {
  // The time may have been changed since this was scheduled.
  Long end = lastMoment("masterEndTime")
  if (end != null && now() - end < 60000) turnMaster("off")
}

private String turnMaster(String to) {
  if (!masterSwitch() || masterIsOn() == (to == "on")) return null
  setMaster(to, "it is the ${to == 'on' ? 'start' : 'end'} time")
  return to
}

// The master has been on as long as any track may stay on (2026-12-21: "put a countdown ... based on Longest any track
// may stay on without a break"; the owner chose for it to turn off at zero). Late or early, it asks the clock.
def masterLimitReached() {
  Long limit = masterLimitAt()
  if (limit == null) return
  if (now() < limit - 1000) {
    scheduleMasterLimit()
    return
  }
  setMaster("off", "it has been on for the longest time a track may stay on")
}

private void scheduleMasterLimit() {
  Long limit = masterLimitAt()
  if (limit == null) return
  long seconds = (limit - now()).intdiv(1000) as long
  runIn(seconds < 1 ? 1 : seconds, "masterLimitReached")
}

// When the master's limit ends it, or null while it is off.
private Long masterLimitAt() {
  if (!masterIsOn() || atomicState.masterOnAt == null) return null
  return (atomicState.masterOnAt as Long) + maxRunSeconds() * 1000
}

// What ends the master's time on first: its end time or its limit.
private Long masterEndsAt() {
  Long end = nextMoment("masterEndTime")
  Long limit = masterLimitAt()
  if (end == null) return limit
  return limit != null && limit < end ? limit : end
}

private void checkTrack(int n, boolean masterOn) {
  // No virtual switch means the track has not been saved yet, or its switch was deleted. Either way it does not run,
  // and devices only just given to it on the page are left alone.
  if (!trackSwitch(n)) {
    if (phase(n) != "off") shutDown(n, "its virtual switch is missing")
    return
  }
  if (!masterOn) {
    if (phase(n) != "off") shutDown(n, "master switch is off")
  } else {
    // The page saves a setting before Done is clicked, so Done alone might come too late.
    stopIfNowStateOff(n)
    checkWindow(n)
    // Half a minute's grace leaves the ordinary case to the track's own timer.
    if (phase(n) != "off" && now() > phaseEnds(n) + 30000) {
      log.warn "${trackName(n)}: its timer did not fire, so the minute check is ending the ${phase(n)} phase"
      endPhase(n)
    }
  }
  repeatOff(n)
}

def phaseEnded(Map data) {
  int n = data.track as Integer
  if (trackList().contains(n)) endPhase(n)
}

def windowEnded(Map data) {
  int n = data.track as Integer
  // Sunrise or sunset can land a minute or two later than was worked out the day before. The minute check then
  // closes the window.
  if (trackList().contains(n) && !currentWindow(n)) checkWindow(n)
}

def logsOff() {
  app.updateSetting("logEnable", [value: "false", type: "bool"])
  log.info "Debug logging turned off"
}

// One track's failure must not stop the others from being turned off, so each is handled on its own.
private void eachTrack(String action, Closure work) {
  trackList().each { n ->
    try {
      work(n)
    } catch (Exception e) {
      log.error "Could not ${action} ${trackName(n)}: ${e.message}"
    }
  }
}

// --- What the trains do ---------------------------------------------------------------------------------------

private void masterTurnedOn(int n) {
  if (!trackSwitch(n)) return
  if (hasSchedule(n)) {
    // Forget the window last seen, so one that is already open counts as just opening.
    save(n, "windowOpen", false)
    checkWindow(n)
  } else {
    beginTrack(n, "master switch is on")
  }
}

private void shutDown(int n, String reason) {
  save(n, "windowOpen", false)
  stopTrack(n, reason)
}

// Every start the track makes by itself comes through here: the master's, its schedule's and a sensor's Continue.
private void beginTrack(int n, String reason) {
  if (stateOff(n)) {
    stopTrack(n, "its State is Off")
    return
  }
  long delay = startDelaySeconds(n)
  if (delay == 0) {
    startRun(n, reason)
  } else {
    setPhase(n, "delay")
    armPhaseTimer(n)
    turnOff(n)
    showTrack(n)
    log.info "${trackName(n)}: waiting ${duration(delay)} to start (${reason})"
  }
}

private void startRun(int n, String reason) {
  // The master may have gone off while this was on its way.
  if (!masterIsOn()) {
    shutDown(n, "master switch is off")
    return
  }
  if (sharedWith(n)) {
    log.warn "${trackName(n)}: not started, it shares a device with ${sharedWith(n).join(', ')}"
    stopTrack(n, "shares a device with another track")
    return
  }
  setPhase(n, "running")
  // The off is scheduled before the on is sent, so no failure between the two can leave a train with no off.
  armPhaseTimer(n)
  devices(n).each { device -> send(n, device, "on") }
  showTrack(n)
  // Naming the devices shows, in the log, that the command went to the right one (2026-12-15: the virtual device showed
  // on and the real one did not).
  log.info "${trackName(n)}: ON (${reason}), sent on to ${deviceNames(devices(n)) ?: 'no device'}"
}

private void rest(int n, String reason) {
  setPhase(n, "resting")
  armPhaseTimer(n)
  turnOff(n)
  showTrack(n)
  log.info "${trackName(n)}: OFF for ${duration(restSeconds(n))} (${reason})"
}

private void stopTrack(int n, String reason) {
  boolean wasOff = phase(n) == "off"
  setPhase(n, "off")
  save(n, "offReason", reason.toString())
  turnOff(n)
  showTrack(n)
  if (wasOff) debug "${trackName(n)}: off (${reason})"
  else log.info "${trackName(n)}: OFF (${reason})"
}

// Sent whatever the devices say their state is: a lost report is no reason to skip an off.
private void turnOff(int n) {
  devices(n).each { device -> send(n, device, "off") }
}

// Z-Wave commands do get lost, so until a device reports off, keep telling it. One turned on by hand never gets this
// far: it sends an event, and deviceHandler starts the track.
private void repeatOff(int n) {
  if (phase(n) == "running") return
  List stillOn = devices(n).findAll { usesChannel(n, it) ? channelStillOn(n, it) : it.currentValue("switch") == "on" }
  if (!stillOn) {
    if (saved(n, "offRepeats")) save(n, "offRepeats", 0)
    return
  }
  int repeats = ((saved(n, "offRepeats") ?: 0) as Integer) + 1
  save(n, "offRepeats", repeats)
  // Once an hour in the log, or an unplugged outlet would fill it.
  if (repeats % 60 == 1) log.warn "${trackName(n)}: should be off, turning off again: ${deviceNames(stillOn)}"
  stillOn.each { device -> send(n, device, "off") }
}

// One device failing must not keep the command from the rest of the track.
private void send(int n, device, String command) {
  save(n, "commandAt" + device.id, now())
  // Before the on itself, which a device last told the master was off would refuse.
  if (command == "on") tellMaster(n, device)
  try {
    if (usesChannel(n, device)) {
      // One channel of a shared colour device (2026-12-20): on or off, the device gets the mix of every train on it.
      if (command == "on") save(n, "sentLevel" + device.id, channelLevel(n, device))
      sendMix(device)
    } else if (command == "on" && usesLevel(n, device)) {
      // Never on() for a dimmer: that brings back whatever level it last had. Setting a level turns it on by itself.
      int level = levelFor(n, device)
      save(n, "sentLevel" + device.id, level)
      if (level > 0) device.setLevel(level)
      else device.off()
    } else if (command == "on") {
      device.on()
    } else {
      device.off()
    }
  } catch (Exception e) {
    log.error "${trackName(n)}: could not turn ${command} ${device.displayName}: ${e.message}"
  }
}

// --- What the track shows --------------------------------------------------------------------------------------

private void showTrack(int n) {
  def track = trackSwitch(n)
  if (!track) return
  // The hub drops an event that changes nothing, so this can be called freely.
  track.sendEvent(name: "switch", value: phase(n) == "running" ? "on" : "off")
  if (devices(n).any { usesLevel(n, it) }) track.sendEvent(name: "level", value: trackLevel(n), unit: "%")
  track.sendEvent(name: "tile", value: tileFrame(n))
  showDeviceTiles(n)
  // The lights of the sensors that control this track follow it.
  sensorList().findAll { controlledTrack(it) == n }.each { c -> showSensorLight(c) }
}

// The track has one level and may have several dimmers. It shows the highest of them, and moving it sets them all.
private int trackLevel(int n) {
  return devices(n).findAll { usesLevel(n, it) }.collect { levelFor(n, it) }.max() ?: 0
}

private void setTrackLevel(int n, int level) {
  List dimmers = devices(n).findAll { usesLevel(n, it) }
  if (!dimmers) return
  dimmers.each { device ->
    // Saved twice: the setting for the page to show, and liveLevel because a changed setting may not be readable until
    // the hub next runs the app.
    save(n, "liveLevel" + device.id, level)
    app.updateSetting(levelKey(n, device), [value: level, type: "number"])
    if (phase(n) == "running") send(n, device, "on")
  }
  showTrack(n)
  log.info "${trackName(n)}: level set to ${level}%"
}

// When the track will next turn on or off, as [at: a moment, to: "On" or "Off"], or null if nothing is coming.
private Map nextChange(int n) {
  // Held on by a sensor, it waits for Device 2, not the clock. The longest run allowed still ends it.
  if (heldOn(n)) return null
  String current = phase(n)
  Map window = hasSchedule(n) ? currentWindow(n) : null
  // The master's limit ends it as surely as its end time (2026-12-21).
  Long masterEnd = masterIsOn() ? masterEndsAt() : null
  // Whatever the track's own times say, it goes no further than its schedule or the master's end time.
  long limit = farFuture()
  if (window) limit = window.end as Long
  if (masterEnd != null && masterEnd < limit) limit = masterEnd

  long at = phaseEnds(n)
  if (current == "running") {
    if (endless(n) && masterEnd == null) return null
    return [at: at < limit ? at : limit, to: "Off"]
  }
  if (current != "off" && at < limit && allowedNow(n)) return [at: at, to: "On"]
  Long next = nextStart(n)
  return next == null ? null : [at: next, to: "On"]
}

// The next time the track will start by itself: when the master's start time comes round, when its own schedule begins,
// or for a track with both, when the two first overlap.
private Long nextStart(int n) {
  if (stateOff(n) || heldBySensor(n)) return null
  long delay = startDelaySeconds(n) * 1000
  List windows = hasSchedule(n) ? (-1..8).collect { windowOn(n, it) }.findAll { it != null } : []

  for (Map session in masterSessions()) {
    long from = session.from as Long
    long until = session.until as Long
    if (!hasSchedule(n)) {
      // With the master already on, its start has been and gone.
      if (!session.current && from + delay < until) return from + delay
    } else {
      for (Map window in windows) {
        long begins = window.begins as Long
        long ends = window.end as Long
        if (session.current && begins <= from) continue
        if (begins < from) begins = from
        if (begins < ends && begins + delay < ends && begins + delay < until) return begins + delay
      }
    }
  }
  return null
}

// When the master is on: now, if it is, and then each day from its start time to its end time.
private List masterSessions() {
  List sessions = []
  long after = now()
  if (masterIsOn()) {
    Long end = masterEndsAt()
    sessions << [from: now(), until: end ?: farFuture(), current: true]
    after = end ?: farFuture()
  }
  List starts = (0..8).collect { momentOn("masterStartTime", it) }.findAll { it != null && it >= after }
  List ends = (0..9).collect { momentOn("masterEndTime", it) }.findAll { it != null }
  starts.each { start ->
    sessions << [from: start, until: ends.find { it > start } ?: farFuture(), current: false]
  }
  return sessions
}

// --- The dashboard tile ---------------------------------------------------------------------------------------

// An Attribute tile only shows things, so what it shows is a small page of the app's own, which can have a switch that
// works and count the seconds by itself. Events once a second from every track would be a lot to ask of the hub.
private String tileFrame(int n) {
  String token = atomicState.accessToken
  if (!token) return "Turn on OAuth for Model Train Controller in Apps Code"
  // The version changes with what there is to show. That changes the attribute, and the dashboard reloads the tile.
  Map next = nextChange(n)
  String version = (phase(n) + masterIsOn() + next?.at + next?.to + stoppedByName(n) + offRed() + appVersion() +
                    trackSwitch(n)?.displayName + tileColour(n)).hashCode().toString()
  // Over the whole tile, as a sensor's is, so its blue fills it (2026-12-17: the dashboard's CSS alone left it grey).
  return "<div style='position:absolute;top:0;left:0;right:0;bottom:0'><iframe src='/apps/api/" + app.id + "/track/" + n +
         "?access_token=" + token + "&amp;v=" + version +
         "' style='position:absolute;top:0;left:0;height:100%;width:100%;border:none'></iframe></div>"
}

// Asked for from the page and nowhere else: the hub saves the token in state, which must not be mixed with the
// atomicState writes of a running track.
private boolean haveAccessToken() {
  if (atomicState.accessToken) return true
  try {
    createAccessToken()
    return true
  } catch (Exception e) {
    debug "no access token, OAuth is not enabled: ${e.message}"
    return false
  }
}

private Integer requestedTrack() {
  String n = params.n
  return trackList().find { it.toString() == n && trackSwitch(it) }
}

private String tileJson(int n) {
  Map next = nextChange(n)
  // Time left rather than a time of day: the tablet's clock need not agree with the hub's.
  Long left = next ? (next.at as Long) - now() : null
  return groovy.json.JsonOutput.toJson([on: phase(n) == "running", master: masterIsOn(), left: left, to: next?.to,
                                       stopped: stoppedByName(n), name: trackSwitch(n)?.displayName])
}

def tileState() {
  Integer n = requestedTrack()
  if (n == null) return render(status: 404, contentType: "text/plain", data: "No such track")
  return render(status: 200, contentType: "application/json", data: tileJson(n))
}

def tileTurn() {
  Integer n = requestedTrack()
  if (n == null) return render(status: 404, contentType: "text/plain", data: "No such track")
  if (params.to == "on") turnOnByHand(n, "turned on from its dashboard tile")
  else if (params.to == "off") turnOffByHand(n, "turned off from its dashboard tile")
  return render(status: 200, contentType: "application/json", data: tileJson(n))
}

def tilePage() {
  Integer n = requestedTrack()
  if (n == null) return render(status: 404, contentType: "text/plain", data: "No such track")
  return render(status: 200, contentType: "text/html", data: tileHtml().replace("TRACK_STATE", tileJson(n)).replace("OFF_RED", offRed()).replace("TRACK_BLUE", tileColour(n)))
}

// --- The master's tile (2026-12-21) -------------------------------------------------------------------------------
// The track tile's page, with the master's switch and, while it is on, hours, minutes and seconds to its off: the earlier
// of its end time and its limit. Off, it counts down to its start time if it has one. Its background is green
// (2026-12-21, 2.2.73: "I want its background green"), the dark green of a triggered sensor; until then it kept the
// dashboard's own colours, as the owner had wanted for the master (2026-12-18).

private String masterGreen() {
  return "#347739"
}

private void showMaster() {
  def master = masterSwitch()
  if (!master?.hasAttribute("tile")) return
  String token = atomicState.accessToken
  if (!token) {
    master.sendEvent(name: "tile", value: "Turn on OAuth for Model Train Controller in Apps Code")
    return
  }
  Map next = masterNext()
  String version = (masterIsOn().toString() + next?.at + next?.to + offRed() + appVersion() + master.displayName +
                    masterGreen()).hashCode().toString()
  master.sendEvent(name: "tile", value: "<div style='position:absolute;top:0;left:0;right:0;bottom:0'><iframe src='/apps/api/" +
                   app.id + "/master?access_token=" + token + "&amp;v=" + version +
                   "' style='position:absolute;top:0;left:0;height:100%;width:100%;border:none'></iframe></div>")
}

private Map masterNext() {
  if (masterIsOn()) {
    Long end = masterEndsAt()
    return end == null ? null : [at: end, to: "Off"]
  }
  Long start = nextMoment("masterStartTime")
  return start == null ? null : [at: start, to: "On"]
}

private String masterJson() {
  Map next = masterNext()
  Long left = next ? (next.at as Long) - now() : null
  return groovy.json.JsonOutput.toJson([on: masterIsOn(), master: true, left: left, to: next?.to, stopped: null,
                                       name: masterSwitch()?.displayName, hms: true])
}

// Every way the master is turned, so its own driver and the hub's Virtual Switch, if that had to be used, both work.
private void setMaster(String to, String reason) {
  def master = masterSwitch()
  if (!master || masterIsOn() == (to == "on")) return
  log.info "${masterName()}: turning ${to}, ${reason}"
  // Set before the event, so the tile's answer to its own switch already has the countdown. masterHandler sets it again.
  if (to == "on") atomicState.masterOnAt = now()
  if (master.hasAttribute("tile")) master.sendEvent(name: "switch", value: to)
  else if (to == "on") master.on()
  else master.off()
}

def masterTileState() {
  if (!masterSwitch()) return render(status: 404, contentType: "text/plain", data: "No master switch")
  return render(status: 200, contentType: "application/json", data: masterJson())
}

def masterTileTurn() {
  if (!masterSwitch()) return render(status: 404, contentType: "text/plain", data: "No master switch")
  if (params.to in ["on", "off"]) setMaster(params.to as String, "turned ${params.to} from its dashboard tile")
  return render(status: 200, contentType: "application/json", data: masterJson())
}

def masterTilePage() {
  if (!masterSwitch()) return render(status: 404, contentType: "text/plain", data: "No master switch")
  return render(status: 200, contentType: "text/html", data: tileHtml().replace("TRACK_STATE", masterJson())
                                                         .replace("OFF_RED", offRed()).replace("TRACK_BLUE", masterGreen()))
}

private String tileHtml() {
  return '''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Track</title>
<style>
  html, body { height: 100%; margin: 0; background: transparent; overflow: hidden; }
  /* A medium blue (2026-12-17), drawn by the page itself so it fills the tile. */
  body { background: TRACK_BLUE; }
  #name { position: absolute; left: 0; right: 0; bottom: 0; padding: 0 4px 3px; font-size: 13px; line-height: 1.2;
          text-align: center; white-space: normal; overflow-wrap: anywhere; }
  /* Near the top of the tile, not its middle, with the text close under it and smaller (2026-12-17). */
  body { display: flex; flex-direction: column; align-items: center; justify-content: flex-start; gap: 4px;
         padding-top: 8px; box-sizing: border-box;
         font-family: Roboto, Arial, sans-serif; color: #fff; text-shadow: 0 1px 2px #000, 0 0 3px #000; }
  /* Half the height it was (2026-12-17), and half the width to keep its shape. */
  #switch { position: relative; width: 42px; height: 21px; padding: 0; border: 2px solid #fff; border-radius: 13px;
            background: OFF_RED; cursor: pointer; transition: background .2s; box-sizing: content-box; }
  /* Red off and green on (2026-12-16; off was grey). The red is the dashboard's own for a switch that is off. */
  #switch[aria-checked=true] { background: #2e9e4f; }
  #switch:focus-visible { outline: 3px solid #8ab4f8; outline-offset: 2px; }
  #switch:disabled { opacity: .6; }
  #knob { position: absolute; top: 2px; left: 2px; width: 17px; height: 17px; border-radius: 50%; background: #fff;
          transition: left .2s; }
  #switch[aria-checked=true] #knob { left: 23px; }
  #time { font-size: 13px; font-weight: 500; min-height: 16px; white-space: nowrap;
          font-variant-numeric: tabular-nums; }
  /* "Stopped by" and a sensor's name is longer than a countdown (2026-12-16): smaller, and wrapped if need be. */
  #time.long { font-size: 10px; line-height: 12px; white-space: normal; text-align: center; max-width: 95%;
               overflow-wrap: anywhere; }
</style>
</head>
<body>
<button id="switch" type="button" role="switch" aria-checked="false" aria-label="Track"><span id="knob"></span></button>
<div id="time"></div>
<div id="name"></div>
<script>
  var state = TRACK_STATE;
  var received = Date.now();
  var asked = Date.now();
  var button = document.getElementById("switch");
  var time = document.getElementById("time");
  var names = document.getElementById("name");

  function two(number) { return (number < 10 ? "0" : "") + number; }

  function clock(seconds) {
    var hours = Math.floor(seconds / 3600);
    var minutes = Math.floor(seconds / 60) % 60;
    // The master's always has its hours, 0:04:59 (2026-12-21: "hours, minutes & seconds").
    return (hours || state.hms ? hours + ":" + two(minutes) : minutes) + ":" + two(seconds % 60);
  }

  function secondsLeft() {
    return Math.max(0, Math.ceil((state.left - (Date.now() - received)) / 1000));
  }

  // The dashboard's own tile around this page (2026-12-17): its grey still showed on the right and bottom, past the box
  // the page is in. The page and the dashboard are both the hub's, so the page can reach its tile and colour it, and
  // let itself cover the tile. Done on every draw, as the dashboard may set the tile's style again. Where the
  // dashboard is elsewhere, as with a cloud link, the browser refuses, and the dashboard's CSS has to do.
  function fillTile(colour) {
    try {
      var frame = window.frameElement;
      var tile = frame && frame.closest(".tile");
      if (!tile) return;
      tile.style.setProperty("position", "relative", "important");
      tile.style.setProperty("padding", "0", "important");
      // The master's keeps the dashboard's own colours (2026-12-21), and is only laid out.
      if (colour) {
        tile.style.setProperty("background", colour, "important");
        tile.style.setProperty("box-shadow", "none", "important");
        tile.style.setProperty("border-color", colour, "important");
      }
      Array.prototype.forEach.call(tile.querySelectorAll(".tile-contents, .tile-primary"), function (box) {
        box.style.setProperty("position", "static", "important");
      });
      var title = tile.querySelector(".tile-title");
      if (title) title.style.setProperty("visibility", "hidden", "important");
      // The same device's other tiles on this dashboard, such as a track's Dimmer tile (2026-12-18: "Color the dimmer
      // tiles too"), found by the device's name in their titles: a tile's number can change, its title does not.
      var name = (state.name || "").trim();
      if (!name || !colour) return;
      Array.prototype.forEach.call(tile.ownerDocument.querySelectorAll(".tile"), function (other) {
        var heading = other === tile ? null : other.querySelector(".tile-title");
        if (heading && heading.textContent.trim() === name) other.style.setProperty("background", colour, "important");
      });
    } catch (e) {}
  }

  function draw() {
    fillTile(state.plain ? null : "TRACK_BLUE");
    button.setAttribute("aria-checked", state.on ? "true" : "false");
    names.textContent = state.name || "";
    time.className = state.stopped ? "long" : "";
    if (state.stopped) time.textContent = "Stopped by " + state.stopped;
    else if (state.to) time.textContent = clock(secondsLeft()) + " to " + state.to;
    else time.textContent = state.master ? (state.on ? "On" : "Off") : "Master is off";
  }

  function ask(path, method) {
    asked = Date.now();
    return fetch(location.pathname + path + location.search, { method: method, cache: "no-store" })
      .then(function (reply) {
        if (!reply.ok) throw new Error(reply.status);
        return reply.json();
      })
      .then(function (answer) {
        state = answer;
        received = Date.now();
        draw();
      });
  }

  button.onclick = function () {
    button.disabled = true;
    ask("/turn/" + (state.on ? "off" : "on"), "POST")
      .catch(function () { time.textContent = "No answer from the hub"; })
      .then(function () { button.disabled = false; });
  };

  // The dashboard reloads this page when the track changes. Asking as well covers a change it did not hear about:
  // every 5 seconds once the time is up, otherwise once a minute.
  setInterval(function () {
    if (button.disabled) return;
    var wait = state.to && secondsLeft() === 0 ? 5000 : 60000;
    if (!document.hidden && Date.now() - asked > wait) ask("/state", "GET").catch(function () {});
    draw();
  }, 1000);
  draw();
</script>
</body>
</html>'''
}

// --- A Motor Control device's tile (2026-12-28, 2.3.2) ----------------------------------------------------------
// "I want the current on the Motor Control - Track n tiles. If necessary make the tiles 2 tiles high." A Dimmer tile
// shows only a level, so a device that can hold a page of the app's own, as the Shelly's outputs on the Model Train
// Controller Channel driver can, gets this one in its place: its switch, its level and the current the Shelly measures.
// It works the device itself, as the Dimmer tile did (2.2.69): on starts the track's run, off or 0 stops it, and a new
// level lasts until the app next sets one. It asks for the current every 5 seconds, so the hub sends no event for it.

private List tiledDevices(int n) {
  if (controlType(n) != "Motor Controller") return []
  return devices(n).findAll { hasLevel(it) && it.hasAttribute("tile") && it.hasCommand("setTile") }
}

// A Shelly output's device refuses On and Set Level while the master is off, and says so (2027-01-01, the owner's
// request). It is told every minute as well, as it takes silence to mean the app is gone.
private void tellMaster(int n, device) {
  if (!device.hasCommand("setMasterSwitchState")) return
  try {
    device.setMasterSwitchState(masterIsOn() ? "is on" : "is off")
  } catch (Exception e) {
    log.warn "${trackName(n)}: could not tell ${device.displayName} about the master switch: ${e.message}"
  }
}

// Set Master Switch State pressed on a Shelly output's own page (2027-01-01). The app's own "on" and "off" come here too,
// and are not requests.
def masterAsked(evt) {
  String to = (evt.value ?: "").toString()
  if (!(to in ["turn on", "turn off"])) return
  setMaster(to - "turn ", "turned ${to - 'turn '} from ${evt.displayName}")
  // Answered even if the master was that already, or the device would go on showing the request.
  String id = evt.deviceId.toString()
  trackList().each { n -> devices(n).findAll { it.id.toString() == id }.each { device -> tellMaster(n, device) } }
}

private void showDeviceTiles(int n) {
  devices(n).each { device -> tellMaster(n, device) }
  tiledDevices(n).each { device ->
    try {
      String frame = deviceFrame(n, device)
      if (device.currentValue("tile") != frame) device.setTile(frame)
    } catch (Exception e) {
      debug "${trackName(n)}: could not give ${device.displayName} its tile: ${e.message}"
    }
  }
}

// A device's own page in Hubitat shows its attributes as well, this one included, and until 2.4.11 the page lay over all
// of it, hiding Commands, Preferences and every other tab (2027-01-01). So it is a pixel in size until it finds itself
// in a dashboard's tile, where fillTile spreads it out.
private String deviceFrame(int n, device) {
  String token = atomicState.accessToken
  if (!token) return "Turn on OAuth for Model Train Controller in Apps Code"
  String version = (appVersion() + device.displayName + tileColour(n) + offRed()).hashCode().toString()
  return pixelFrame("/device/" + device.id, token, version)
}

private String pixelFrame(String path, String token, String version) {
  return "<div style='width:1px;height:1px;overflow:hidden'><iframe src='/apps/api/" + app.id + path +
         "?access_token=" + token + "&amp;v=" + version +
         "' style='display:block;height:100%;width:100%;border:none'></iframe></div>"
}

private Map requestedDevice() {
  String id = params.id
  for (n in trackList()) {
    def device = tiledDevices(n as Integer).find { it.id.toString() == id }
    if (device) return [n: n as Integer, device: device]
  }
  return null
}

private String deviceJson(Map found) {
  def device = found.device
  def amps = device.currentValue("amperage", true)
  def level = device.currentValue("level", true)
  return groovy.json.JsonOutput.toJson([on: device.currentValue("switch", true) == "on", level: level != null ? level as Integer : 0,
                                       amps: amps != null ? (amps as BigDecimal).setScale(2, java.math.RoundingMode.HALF_UP).toString() : null,
                                       master: masterIsOn(), name: device.displayName])
}

def deviceTileState() {
  Map found = requestedDevice()
  if (!found) return render(status: 404, contentType: "text/plain", data: "No such device")
  return render(status: 200, contentType: "application/json", data: deviceJson(found))
}

def deviceTileTurn() {
  Map found = requestedDevice()
  if (!found) return render(status: 404, contentType: "text/plain", data: "No such device")
  try {
    if (params.to == "on") found.device.on()
    else if (params.to == "off") found.device.off()
  } catch (Exception e) {
    log.error "${trackName(found.n)}: could not turn ${params.to} ${found.device.displayName} from its tile: ${e.message}"
  }
  return render(status: 200, contentType: "application/json", data: deviceJson(found))
}

def deviceTileLevel() {
  Map found = requestedDevice()
  if (!found) return render(status: 404, contentType: "text/plain", data: "No such device")
  String v = params.v
  if (v?.isInteger() && (v as Integer) >= 0 && (v as Integer) <= 100) {
    try {
      found.device.setLevel(v as Integer)
    } catch (Exception e) {
      log.error "${trackName(found.n)}: could not set ${found.device.displayName} to ${v}% from its tile: ${e.message}"
    }
  }
  return render(status: 200, contentType: "application/json", data: deviceJson(found))
}

def deviceTilePage() {
  Map found = requestedDevice()
  if (!found) return render(status: 404, contentType: "text/plain", data: "No such device")
  return render(status: 200, contentType: "text/html", data: deviceTileHtml().replace("DEVICE_STATE", deviceJson(found))
                                                         .replace("OFF_RED", offRed()).replace("TRACK_BLUE", tileColour(found.n)))
}

private String deviceTileHtml() {
  return '''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Motor Control</title>
<style>
  html, body { height: 100%; margin: 0; overflow: hidden; }
  body { background: TRACK_BLUE; display: flex; flex-direction: column; align-items: center; justify-content: flex-start;
         gap: 6px; padding-top: 8px; box-sizing: border-box; font-family: Roboto, Arial, sans-serif; color: #fff;
         text-shadow: 0 1px 2px #000, 0 0 3px #000; }
  #name { position: absolute; left: 0; right: 0; bottom: 0; padding: 0 4px 3px; font-size: 13px; line-height: 1.2;
          text-align: center; white-space: normal; overflow-wrap: anywhere; }
  /* The track tile's switch, so the two read alike. */
  #switch { position: relative; width: 42px; height: 21px; padding: 0; border: 2px solid #fff; border-radius: 13px;
            background: OFF_RED; cursor: pointer; transition: background .2s; box-sizing: content-box; }
  #switch[aria-checked=true] { background: #2e9e4f; }
  #switch:focus-visible { outline: 3px solid #8ab4f8; outline-offset: 2px; }
  #switch:disabled { opacity: .6; }
  #knob { position: absolute; top: 2px; left: 2px; width: 17px; height: 17px; border-radius: 50%; background: #fff;
          transition: left .2s; }
  #switch[aria-checked=true] #knob { left: 23px; }
  #level { width: 80%; accent-color: #fff; cursor: pointer; }
  #level:disabled { opacity: .5; cursor: default; }
  #levelText { font-size: 13px; font-weight: 500; font-variant-numeric: tabular-nums; }
  #amps { font-size: 22px; font-weight: 500; font-variant-numeric: tabular-nums; }
  #ampsLabel { font-size: 10px; margin-top: -6px; }
</style>
</head>
<body>
<button id="switch" type="button" role="switch" aria-checked="false" aria-label="Motor Control"><span id="knob"></span></button>
<input id="level" type="range" min="0" max="100" step="1" aria-label="Level">
<div id="levelText"></div>
<div id="amps"></div>
<div id="ampsLabel">current</div>
<div id="name"></div>
<script>
  var state = DEVICE_STATE;
  var asked = Date.now();
  var sliding = false;
  var busy = false;
  var button = document.getElementById("switch");
  var level = document.getElementById("level");
  var levelText = document.getElementById("levelText");
  var amps = document.getElementById("amps");
  var ampsLabel = document.getElementById("ampsLabel");
  var names = document.getElementById("name");

  // As the track tile's page does: colour the dashboard's tile around this page and let the page cover it.
  function fillTile(colour) {
    try {
      var frame = window.frameElement;
      var tile = frame && frame.closest(".tile");
      if (!tile) return;
      // The page comes a pixel in size, and is only made the size of its tile on a dashboard (see deviceFrame).
      var holder = frame.parentElement;
      if (holder !== tile) holder.style.cssText = "position:absolute;top:0;left:0;right:0;bottom:0";
      tile.style.setProperty("position", "relative", "important");
      tile.style.setProperty("padding", "0", "important");
      tile.style.setProperty("background", colour, "important");
      tile.style.setProperty("box-shadow", "none", "important");
      tile.style.setProperty("border-color", colour, "important");
      Array.prototype.forEach.call(tile.querySelectorAll(".tile-contents, .tile-primary"), function (box) {
        box.style.setProperty("position", "static", "important");
      });
      var title = tile.querySelector(".tile-title");
      if (title) title.style.setProperty("visibility", "hidden", "important");
    } catch (e) {}
  }

  function draw() {
    fillTile("TRACK_BLUE");
    button.setAttribute("aria-checked", state.on ? "true" : "false");
    // With the master off nothing may be turned on (2027-01-01). One that is on all the same can still be turned off.
    var locked = !state.master;
    button.disabled = busy || (locked && !state.on);
    level.disabled = locked;
    if (!sliding || locked) level.value = state.level;
    levelText.textContent = locked ? "Master is off" : (sliding ? level.value : state.level) + "%";
    // A device that gives no current, or none yet, shows none rather than 0 A.
    var known = state.amps !== null && state.amps !== undefined;
    amps.textContent = known ? state.amps + " A" : "";
    ampsLabel.style.display = known ? "" : "none";
    names.textContent = state.name || "";
  }

  function ask(path, method) {
    asked = Date.now();
    return fetch(location.pathname + path + location.search, { method: method, cache: "no-store" })
      .then(function (reply) {
        if (!reply.ok) throw new Error(reply.status);
        return reply.json();
      })
      .then(function (answer) {
        state = answer;
        draw();
      });
  }

  // The Shelly is read back a moment after a command, so the answer to the command itself may not show it yet.
  function settle() {
    setTimeout(function () { ask("/state", "GET").catch(function () {}); }, 1500);
  }

  button.onclick = function () {
    busy = true;
    button.disabled = true;
    ask("/turn/" + (state.on ? "off" : "on"), "POST")
      .then(function () { busy = false; draw(); },
            function () { busy = false; draw(); levelText.textContent = "No answer from the hub"; })
      .then(settle);
  };

  level.oninput = function () { sliding = true; draw(); };
  level.onchange = function () {
    ask("/level/" + level.value, "POST")
      .catch(function () { levelText.textContent = "No answer from the hub"; })
      .then(function () { sliding = false; settle(); });
  };

  setInterval(function () {
    if (!document.hidden && !sliding && !busy && Date.now() - asked > 5000) ask("/state", "GET").catch(function () {});
  }, 1000);
  draw();
</script>
</body>
</html>'''
}

// --- A Shelly's tile (2027-01-01, 2.4.17) --------------------------------------------------------------------------
// "I would like a tile added to the dashboard for each Shelly that will be colored Red, Yellow or green": Offline, Startup
// or Online, two tiles high, with each of its five channels Online or Offline. The app is given the Shelly's outputs, not
// the Shelly, so it reads the state from one of them, finds the Shelly's id by it, and sends the page back through it.

// The Shelly's device id: one of its outputs. Empty for a Shelly whose drivers are older than this.
private Map shellys() {
  Map found = [:]
  allDevices().findAll { it.hasCommand("setShellyTile") }.each { device ->
    try {
      String id = device.getParentDeviceId()?.toString()
      if (id && !found[id] && device.currentValue("shelly")) found[id] = device
    } catch (Exception e) {
      debug "${device.displayName}: could not find its Shelly: ${e.message}"
    }
  }
  return found
}

private void showShellyTiles() {
  String token = atomicState.accessToken
  String version = (appVersion() + offRed() + masterGreen()).hashCode().toString()
  shellys().each { id, device ->
    try {
      // The hub drops an event that changes nothing. A pixel in size until it is on a dashboard, as deviceFrame's is.
      device.setShellyTile(token ? pixelFrame("/shelly/" + id, token, version) : "Turn on OAuth for Model Train Controller in Apps Code")
    } catch (Exception e) {
      debug "${device.displayName}: could not give its Shelly a tile: ${e.message}"
    }
  }
}

// A Shelly seen for the first time gets its tile without a Save ("Add the tiles for the Shellys automatically").
private void addNewShellys() {
  List known = (atomicState.shellysKnown ?: []) as List
  List here = shellys().keySet() as List
  if (!here.any { !known.contains(it) } || !chosenDashboards()) return
  atomicState.shellysKnown = (known + here).unique()
  runIn(3, "updateDashboards")
}

// Add Status Tile pressed on a Shelly's own page. All its outputs pass it on, so it can come here up to five times.
def shellyTileAsked(evt) {
  String from = evt.deviceId.toString()
  String id = allDevices().find { it.id.toString() == from }?.getParentDeviceId()?.toString()
  if (!id || !shellys()[id]) return
  if (!(chosenDashboards() - newDashboard())) {
    tellShelly(id, "No dashboard is ticked. In Model Train Controller open Everything Else, tick one under Dashboards and click Save.")
    return
  }
  atomicState.shellysAsked = (((atomicState.shellysAsked ?: []) as List) + id).unique()
  runIn(2, "updateDashboards")
}

private void tellShelly(String id, String text) {
  try {
    shellys()[id]?.setShellyMessage(text)
  } catch (Exception e) {
    debug "could not answer Shelly ${id}: ${e.message}"
  }
}

def shellyTileState() {
  def device = shellys()[params.id?.toString()]
  if (!device) return render(status: 404, contentType: "text/plain", data: "No such Shelly")
  return render(status: 200, contentType: "application/json", data: device.currentValue("shelly", true))
}

def shellyTilePage() {
  def device = shellys()[params.id?.toString()]
  if (!device) return render(status: 404, contentType: "text/plain", data: "No such Shelly")
  // A name could hold the end of a script; JSON may write its < another way.
  return render(status: 200, contentType: "text/html",
                data: shellyTileHtml().replace("SHELLY_STATE", device.currentValue("shelly", true).toString().replace("<", "\\u003c"))
                                      .replace("OFF_RED", offRed()).replace("ON_GREEN", masterGreen()))
}

private String shellyTileHtml() {
  return '''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Shelly</title>
<style>
  html, body { height: 100%; margin: 0; overflow: hidden; }
  body { display: flex; flex-direction: column; align-items: center; padding: 8px 4px 4px; box-sizing: border-box;
         font-family: Roboto, Arial, sans-serif; color: #fff; }
  body.startup { color: #000; }
  #state { font-size: 20px; font-weight: 700; line-height: 1.2; }
  #channels { flex: 1; display: flex; flex-direction: column; justify-content: center; gap: 3px; margin: 0; padding: 0;
              list-style: none; font-size: 13px; line-height: 1.25; }
  #channels li { display: flex; align-items: center; gap: 6px; white-space: nowrap; }
  #channels i { width: 9px; height: 9px; border: 1px solid #fff; border-radius: 50%; flex: none; }
  body.startup #channels i { border-color: #000; }
  #name { font-size: 13px; line-height: 1.2; text-align: center; overflow-wrap: anywhere; }
</style>
</head>
<body>
<div id="state" role="status"></div>
<ul id="channels"></ul>
<div id="name"></div>
<script>
  var shelly = SHELLY_STATE;
  var misses = 0;
  var COLOURS = { online: "ON_GREEN", startup: "#fbc02d", offline: "OFF_RED", unknown: "#616161" };
  var WORDS = { online: "Online", startup: "Startup", offline: "Offline", unknown: "No answer from the hub" };

  // As the other tiles' pages do: colour the dashboard's tile around this page and let the page cover it.
  function fillTile(colour) {
    try {
      var frame = window.frameElement;
      var tile = frame && frame.closest(".tile");
      if (!tile) return;
      var holder = frame.parentElement;
      if (holder !== tile) holder.style.cssText = "position:absolute;top:0;left:0;right:0;bottom:0";
      tile.style.setProperty("position", "relative", "important");
      tile.style.setProperty("padding", "0", "important");
      tile.style.setProperty("background", colour, "important");
      tile.style.setProperty("box-shadow", "none", "important");
      tile.style.setProperty("border-color", colour, "important");
      Array.prototype.forEach.call(tile.querySelectorAll(".tile-contents, .tile-primary"), function (box) {
        box.style.setProperty("position", "static", "important");
      });
      var title = tile.querySelector(".tile-title");
      if (title) title.style.setProperty("visibility", "hidden", "important");
    } catch (e) {}
  }

  function draw() {
    // Three questions unanswered: green would be a guess by then, so it goes grey.
    var now = misses >= 3 ? "unknown" : (WORDS[shelly.state] ? shelly.state : "offline");
    document.body.className = now;
    document.body.style.background = COLOURS[now];
    fillTile(COLOURS[now]);
    document.getElementById("state").textContent = WORDS[now];
    var list = document.getElementById("channels");
    list.textContent = "";
    if (now !== "unknown") (shelly.channels || []).forEach(function (on, i) {
      var line = document.createElement("li"), dot = document.createElement("i");
      dot.style.background = on ? "#69f07a" : "#b71c1c";
      line.appendChild(dot);
      line.appendChild(document.createTextNode("Channel " + (i + 1) + ": " + (on ? "Online" : "Offline")));
      list.appendChild(line);
    });
    document.getElementById("name").textContent = shelly.name || "";
  }

  setInterval(function () {
    if (document.hidden) return;
    fetch(location.pathname + "/state" + location.search, { cache: "no-store" })
      .then(function (reply) { if (!reply.ok) throw new Error(reply.status); return reply.json(); })
      .then(function (answer) { shelly = answer; misses = 0; draw(); })
      .catch(function () { misses++; draw(); });
  }, 5000);
  draw();
</script>
</body>
</html>'''
}

// --- Arrange Tiles (2027-01-01, 2.4.18) -----------------------------------------------------------------------------
// "I can't drag and drop tiles on the dashboard": the hub's dashboards move a tile only by arrows or a grid in its own
// editor. This page shows a dashboard's tiles as boxes to drag, every one of them and not only the app's. Only row and
// col change, and only when Save is clicked: the layout is read again then, and nothing is written if it is no longer as
// the page last saw it.

private boolean arrangeable(String id) {
  return id && (chosenDashboards() - newDashboard()).contains(id)
}

private def arrangeRefused(int status, String why) {
  return render(status: status, contentType: "text/plain", data: why)
}

def arrangePage() {
  String id = params.id
  if (!arrangeable(id)) return arrangeRefused(404, "That dashboard is not ticked in Model Train Controller.")
  try {
    Map dashboard = readDashboard(id)
    Map layout = readLayout(id, dashboard.token as String)
    return render(status: 200, contentType: "text/html",
                  data: arrangeHtml().replace("ARRANGE_STATE", arrangeJson(dashboard.name as String, layout).replace("<", "\\x3c")))
  } catch (Exception e) {
    log.warn "Arrange Tiles: dashboard ${id} could not be read: ${e.message}"
    return arrangeRefused(500, "The dashboard could not be read: ${e.message}")
  }
}

private String arrangeJson(String name, Map layout) {
  List tiles = layout.tiles as List
  Map names = deviceNamesFor(tiles.collect { it.device?.toString() }.findAll { it?.isInteger() }.unique())
  Map colours = arrangeColours()
  int columns = wholeNumber(layout.cols, 4)
  List shown = tiles.collect { tile ->
    String device = tile.device?.toString()
    int wide = Math.max(1, wholeNumber(tile.colSpan, 1))
    int col = Math.max(1, wholeNumber(tile.col, 1))
    columns = Math.max(columns, col + wide - 1)
    String kind = (tile.template ?: "tile").toString()
    [id: wholeNumber(tile.id, -1), row: Math.max(1, wholeNumber(tile.row, 1)), col: col, wide: wide,
     high: Math.max(1, wholeNumber(tile.rowSpan, 1)), name: names[device] ?: (device?.isInteger() ? "Device " + device : kind),
     kind: kind == "attribute" ? "attribute " + (tile.templateExtra ?: "") : kind, colour: colours[device] ?: "#5f6b7a"]
  }
  int across = wholeNumber(layout.colWidth, 0)
  int down = wholeNumber(layout.rowHeight, 0)
  // Cells with no set size share out the screen, so their shape is anybody's guess.
  BigDecimal shape = across > 0 && down > 0 ? (down as BigDecimal).divide(across as BigDecimal, 3, java.math.RoundingMode.HALF_UP) : 0.8
  return groovy.json.JsonOutput.toJson([name: name, cols: columns, shape: shape, tiles: shown])
}

private Map arrangeColours() {
  Map colours = [:]
  trackList().each { n ->
    (tiledDevices(n) + [trackSwitch(n)]).findAll { it }.each { colours[it.id.toString()] = tileColour(n) }
  }
  sensorList().collect { sensorDevice(it, 1) }.findAll { it }.each { colours[it.id.toString()] = sensorColour() }
  if (masterSwitch()) colours[masterSwitch().id.toString()] = masterGreen()
  return colours
}

// The app can name its own devices and those it was given. The rest of a dashboard's are asked of the hub's own list.
private Map deviceNamesFor(List ids) {
  Map names = [:]
  (getChildDevices() + appDevices()).each { names[it.id.toString()] = it.displayName }
  shellys().each { id, device -> names[id] = parseJson(device.currentValue("shelly") as String)?.name }
  if (ids.any { !names[it] }) {
    try {
      List waiting = [] + ((parseJson(getPage("/hub2/devicesList").text as String)?.devices ?: []) as List)
      while (waiting) {
        def node = waiting.remove(0)
        if (!(node instanceof Map)) continue
        String id = node.data?.id?.toString()
        if (id && node.data?.name && !names[id]) names[id] = node.data.name.toString()
        waiting.addAll((node.children ?: []) as List)
      }
    } catch (Exception e) {
      debug "Arrange Tiles: the hub's device names could not be read: ${e.message}"
    }
  }
  return names
}

// moves is id.row.col.row.col for each tile moved, its old place and then its new, joined by underscores.
def arrangeSave() {
  String id = params.id
  if (!arrangeable(id)) return arrangeRefused(404, "that dashboard is not ticked in Model Train Controller.")
  Map moves = [:]
  for (part in (params.moves ?: "").toString().tokenize("_")) {
    List numbers = part.tokenize(".")
    if (numbers.size() != 5 || numbers.any { !it.isInteger() || (it as Integer) < 0 || (it as Integer) > 10000 } ||
        (numbers[3] as Integer) < 1 || (numbers[4] as Integer) < 1) return arrangeRefused(400, "the places sent could not be read.")
    moves[numbers[0]] = numbers.collect { it as Integer }
  }
  if (!moves) return arrangeRefused(400, "no tile was moved.")
  if (now() - ((atomicState.dashboardsBusy ?: 0) as Long) < 120000) {
    return arrangeRefused(409, "the app is updating the dashboards. Try again in a minute.")
  }
  atomicState.dashboardsBusy = now()
  try {
    Map dashboard = readDashboard(id)
    Map layout = readLayout(id, dashboard.token as String)
    List tiles = layout.tiles as List
    boolean same = tiles.size().toString() == params.count?.toString() && moves.every { tileId, m ->
      List those = tiles.findAll { it.id?.toString() == tileId }
      those.size() == 1 && Math.max(1, wholeNumber(those[0].row, 1)) == m[1] && Math.max(1, wholeNumber(those[0].col, 1)) == m[2]
    }
    if (!same) return arrangeRefused(409, "the dashboard has changed since this page was opened. Refresh this page and arrange it again.")
    // As it was before this arranging, each time; backUpLayout keeps only the first copy ever.
    uploadHubFile("modelTrainController-dashboard-" + id + "-before-arranging.json", groovy.json.JsonOutput.toJson(layout).getBytes("UTF-8"))
    int last = wholeNumber(layout.rows, 1)
    List changed = tiles.collect { tile ->
      List m = moves[tile.id?.toString()] as List
      Map now = m ? (tile as Map) + [row: m[3], col: m[4]] : tile as Map
      if (m) last = Math.max(last, (m[3] as Integer) + Math.max(1, wholeNumber(tile.rowSpan, 1)) - 1)
      now
    }
    saveLayout(id, dashboard.token as String, layout + [tiles: changed, rows: last])
    log.info "Dashboard ${dashboard.name}: ${moves.size()} tiles moved with Arrange Tiles"
    return render(status: 200, contentType: "text/plain", data: "Saved")
  } catch (Exception e) {
    log.error "Arrange Tiles: dashboard ${id} could not be saved: ${e.message}"
    return arrangeRefused(500, "${e.message}")
  } finally {
    atomicState.dashboardsBusy = 0
  }
}

private String arrangeHtml() {
  return '''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Arrange Tiles</title>
<style>
  body { margin: 0; background: #1d2126; color: #fff; font: 15px/1.4 Roboto, Arial, sans-serif; }
  header { position: sticky; top: 0; z-index: 10; background: #2b3138; padding: 10px 16px; display: flex; flex-wrap: wrap;
           gap: 8px 12px; align-items: center; box-shadow: 0 2px 6px #0008; }
  h1 { font-size: 18px; margin: 0 8px 0 0; }
  button.do { font: inherit; padding: 7px 16px; border: 1px solid #8a95a3; border-radius: 6px; background: #3a424c; color: #fff; cursor: pointer; }
  button.do:disabled { opacity: .45; cursor: default; }
  #save:not(:disabled) { background: #2e7d32; border-color: #7ac47e; font-weight: 700; }
  button:focus-visible { outline: 3px solid #8ab4f8; outline-offset: 1px; }
  #said { flex-basis: 100%; min-height: 1.4em; }
  #said.bad { color: #ffb4a9; }
  /* Room at the right to scroll by on a touch screen, where a finger on a tile drags it. */
  #grid { position: relative; margin: 16px 44px 40px 16px; }
  .tile { position: absolute; box-sizing: border-box; padding: 4px; border: 1px solid #0006; border-radius: 6px; overflow: hidden;
          color: #fff; text-shadow: 0 1px 2px #000, 0 0 3px #000; font: inherit; font-size: 12px; line-height: 1.2;
          text-align: center; cursor: grab; touch-action: none; user-select: none; -webkit-user-select: none;
          transition: left .15s, top .15s; }
  .tile b { display: block; overflow-wrap: anywhere; }
  .tile.moved { border: 2px solid #ffd54f; }
  .tile.held { z-index: 5; opacity: .85; cursor: grabbing; transition: none; box-shadow: 0 6px 18px #000; }
  #target { position: absolute; box-sizing: border-box; border: 3px dashed #ffd54f; border-radius: 6px; display: none; z-index: 4; pointer-events: none; }
  @media (prefers-reduced-motion: reduce) { .tile { transition: none; } }
</style>
</head>
<body>
<header>
  <h1 id="title"></h1>
  <button class="do" id="save" type="button" disabled>Save</button>
  <button class="do" id="undo" type="button" disabled>Undo</button>
  <button class="do" id="over" type="button" disabled>Start over</button>
  <div id="said" role="status"></div>
</header>
<div id="grid"><div id="target"></div></div>
<script>
  var board = ARRANGE_STATE;
  var HELP = "Drag a tile to a new place, or select it and use the arrow keys. Nothing changes on the dashboard until you click Save.";
  var tiles = board.tiles, earlier = [], boxes = {}, held = null, saving = false, cellW = 100, cellH = 90;
  var grid = document.getElementById("grid"), target = document.getElementById("target"), said = document.getElementById("said");
  function $(id) { return document.getElementById(id); }

  // --- Where everything goes

  function overlap(a, b) {
    return a.row < b.row + b.high && b.row < a.row + a.high && a.col < b.col + b.wide && b.col < a.col + a.wide;
  }

  function find(list, id) { return list.filter(function (t) { return t.id === id; })[0]; }

  // The tiles with one put at row, col. Dropped mostly on one of its own size, the two change places. Otherwise it goes where it
  // was put, and whatever is in its way moves down just far enough, pushing down what is below it in turn. Tiles that
  // already lay over each other are left so.
  function put(before, id, row, col) {
    var list = before.map(function (t) { return Object.assign({}, t); });
    var me = find(list, id), was = { row: me.row, col: me.col };
    me.row = Math.max(1, row);
    me.col = Math.max(1, Math.min(col, board.cols - me.wide + 1));
    if (me.row === was.row && me.col === was.col) return before;
    var others = list.filter(function (t) { return t !== me; });
    var twin = others.filter(function (t) {
      return t.wide === me.wide && t.high === me.high &&
        (t.wide - Math.abs(t.col - me.col)) * (t.high - Math.abs(t.row - me.row)) * 2 >= t.wide * t.high && overlap(t, me);
    })[0];
    if (twin) {
      me.row = twin.row; me.col = twin.col; twin.row = was.row; twin.col = was.col;
      return list;
    }
    var placed = [me];
    others.sort(function (a, b) { return a.row - b.row || a.col - b.col; }).forEach(function (t) {
      var start = find(before, t.id);
      for (;;) {
        var hit = placed.filter(function (p) { return overlap(p, t) && !(p !== me && overlap(find(before, p.id), start)); })[0];
        if (!hit) break;
        t.row = hit.row + hit.high;
      }
      placed.push(t);
    });
    return list;
  }

  function moved() {
    return tiles.filter(function (t) { var was = find(board.tiles, t.id); return was.row !== t.row || was.col !== t.col; });
  }

  // --- The picture of it

  function size() {
    var room = Math.max(240, document.documentElement.clientWidth - 60);
    cellW = Math.max(6, Math.min(150, room / board.cols));
    cellH = Math.max(6, cellW * board.shape);
  }

  function lay(box, t) {
    box.style.left = (t.col - 1) * cellW + 2 + "px";
    box.style.top = (t.row - 1) * cellH + 2 + "px";
    box.style.width = t.wide * cellW - 4 + "px";
    box.style.height = t.high * cellH - 4 + "px";
  }

  function draw() {
    size();
    var last = 1, tallest = 1, changed = moved();
    tiles.forEach(function (t) {
      last = Math.max(last, t.row + t.high - 1);
      tallest = Math.max(tallest, t.high);
      var box = boxes[t.id];
      if (!box) {
        box = boxes[t.id] = document.createElement("button");
        box.type = "button";
        box.dataset.id = t.id;
        var name = document.createElement("b");
        name.textContent = t.name;
        box.appendChild(name);
        box.appendChild(document.createTextNode(t.kind));
        box.style.background = t.colour;
        box.title = t.name + ", " + t.kind;
        box.addEventListener("pointerdown", take);
        box.addEventListener("keydown", step);
        grid.appendChild(box);
      }
      box.className = "tile" + (changed.indexOf(t) >= 0 ? " moved" : "");
      if (!held || held.id !== t.id) lay(box, t);
    });
    // Room below the last tile to drop one into.
    grid.style.height = (last + tallest * 2) * cellH + "px";
    grid.style.width = board.cols * cellW + "px";
    $("save").disabled = saving || !changed.length;
    $("undo").disabled = saving || !earlier.length;
    $("over").disabled = saving || !changed.length;
  }

  function say(text, bad) { said.textContent = text; said.className = bad ? "bad" : ""; }

  function count() {
    var n = moved().length;
    say(n ? n + (n === 1 ? " tile has" : " tiles have") + " moved, outlined in yellow. Click Save to change the dashboard." : HELP);
  }

  function change(next) {
    if (next === tiles) return;
    earlier.push(tiles);
    tiles = next;
    draw();
    count();
  }

  // --- Dragging

  function take(event) {
    if (saving || held || event.button > 0) return;
    var t = find(tiles, Number(this.dataset.id));
    var place = this.getBoundingClientRect();
    held = { id: t.id, box: this, t: t, pointer: event.pointerId, dx: event.clientX - place.left, dy: event.clientY - place.top,
             x: event.clientX, y: event.clientY, row: t.row, col: t.col };
    try { this.setPointerCapture(event.pointerId); } catch (e) {}
    this.classList.add("held");
    requestAnimationFrame(scroll);
  }

  function follow() {
    var area = grid.getBoundingClientRect();
    var left = held.x - held.dx - area.left, top = held.y - held.dy - area.top;
    held.box.style.left = left + "px";
    held.box.style.top = top + "px";
    held.row = Math.max(1, Math.round(top / cellH) + 1);
    held.col = Math.max(1, Math.min(Math.round(left / cellW) + 1, board.cols - held.t.wide + 1));
    lay(target, { row: held.row, col: held.col, wide: held.t.wide, high: held.t.high });
    target.style.display = "block";
  }

  // Held near the top or bottom of the window, the page scrolls.
  function scroll() {
    if (!held) return;
    var top = document.querySelector("header").offsetHeight + 30, bottom = window.innerHeight - 40;
    var by = held.y < top ? -10 : held.y > bottom ? 10 : 0;
    if (by && held.went) { window.scrollBy(0, by); follow(); }
    requestAnimationFrame(scroll);
  }

  window.addEventListener("pointermove", function (event) {
    if (!held || event.pointerId !== held.pointer) return;
    // A press that only trembles is not a drag.
    if (!held.went && Math.abs(event.clientX - held.x) + Math.abs(event.clientY - held.y) < 5) return;
    held.went = true;
    held.x = event.clientX;
    held.y = event.clientY;
    follow();
  });

  function drop(keep) {
    if (!held) return;
    var was = held;
    held = null;
    target.style.display = "none";
    was.box.classList.remove("held");
    if (keep && was.went) change(put(tiles, was.id, was.row, was.col));
    draw();
  }
  window.addEventListener("pointerup", function (event) { if (held && event.pointerId === held.pointer) drop(true); });
  window.addEventListener("pointercancel", function (event) { if (held && event.pointerId === held.pointer) drop(false); });
  window.addEventListener("keydown", function (event) { if (event.key === "Escape") drop(false); });

  function step(event) {
    var by = { ArrowUp: [-1, 0], ArrowDown: [1, 0], ArrowLeft: [0, -1], ArrowRight: [0, 1] }[event.key];
    if (!by || saving || held) return;
    event.preventDefault();
    var t = find(tiles, Number(this.dataset.id));
    change(put(tiles, t.id, t.row + by[0], t.col + by[1]));
  }

  // --- The buttons

  $("undo").onclick = function () { tiles = earlier.pop(); draw(); count(); };
  $("over").onclick = function () { change(board.tiles); };
  $("save").onclick = function () {
    // Each tile's old place goes too, so the hub can tell whether the dashboard has changed since.
    var list = moved().map(function (t) {
      var was = find(board.tiles, t.id);
      return [t.id, was.row, was.col, t.row, t.col].join(".");
    }).join("_");
    saving = true;
    draw();
    say("Saving...");
    fetch(location.pathname + "/save" + location.search + "&count=" + tiles.length + "&moves=" + list, { method: "POST", cache: "no-store" })
      .then(function (reply) {
        return reply.text().then(function (text) { if (!reply.ok) throw new Error(text); });
      })
      .then(function () {
        saving = false;
        board.tiles = tiles;
        earlier = [];
        draw();
        say("Saved. If the dashboard is open somewhere, refresh it to see the new arrangement.");
      })
      .catch(function (e) {
        saving = false;
        draw();
        say("Not saved: " + (e.message || "no answer from the hub"), true);
      });
  };
  window.addEventListener("beforeunload", function (event) { if (moved().length) event.preventDefault(); });
  window.addEventListener("resize", draw);

  document.title = "Arrange " + board.name;
  $("title").textContent = "Arrange Tiles: " + board.name;
  draw();
  say(tiles.length ? HELP : "This dashboard has no tiles yet.");
</script>
</body>
</html>'''
}

// --- The layout map (2026-12-29, 2.4.1) ---------------------------------------------------------------------------
// The owner's drawing of the layout with a dot for every real sensor, lit while a train is over it and fading after, so
// the dots left behind show which way the train went ("build the live layout map with draggable sensor dots"). A stretch
// of track is named "by clicking start and end points": the page finds the way between them along the drawing itself, so
// any drawing with track darker than its white background will do. Linked to one of the app's tracks, a stretch shows
// that track's state and countdown. The map only shows: nothing on it turns anything on or off.
//
// Since 2.4.19 (2027-01-01) the owner's accessories and signals are on it to scale, each picked from a list, dragged into
// place and named, with a virtual switch and a dashboard tile of its own (atomicState.mapItems). A signal shows red, or a
// crossing gate comes down, while its own switch is on or what it follows has a train: a track, a Control Point (a reed
// switch's own switch) or a sensor. The page works that out from when it last changed, so no timer runs on the hub for it.
// Nothing on the map commands anything, and no train waits for a signal.
//
// The drawing is a file the owner puts in File Manager, not part of the app, as the app is published. Places are in
// ten-thousandths of the drawing's width and height, so a larger copy of the same drawing keeps them. A sensor's are
// saved with the sensor (s3_map1 for its Device 1), and the stretches together in atomicState.mapSections.

private String mapDeviceId() {
  return "modelTrainController-" + app.id + "-map"
}

private mapDevice() {
  return getChildDevice(mapDeviceId())
}

private String mapPicture() {
  return settings.mapPicture?.trim() ?: "layout.png"
}

private boolean mapPictureNamed() {
  return mapPicture() ==~ /[A-Za-z0-9._-]+/
}

private void mapPageSection() {
  section("<b>Layout Map</b>") {
    paragraph "A drawing of your layout, with your own names for its tracks, and your accessories and signals to scale. Each " +
              "one you add gets a virtual switch, and a tile on the dashboards ticked under Everything Else. Deleting it from " +
              "the map deletes both. Boxes on the map show or hide each kind, there and on its dashboard alike."
    input(name: "mapPicture", type: "text", title: "File name of the drawing in the hub's File Manager",
          description: "A PNG, JPG or SVG on a white background, which the map turns into white track on black. Upload it under Settings, File Manager",
          defaultValue: "layout.png", required: false, submitOnChange: true)
    if (!mapPictureNamed()) {
      paragraph "<b>That file name cannot be used.</b> Use letters, numbers, dots, dashes and underscores only."
    }
    input(name: "mapInches", type: "decimal", title: "Width of the drawing on the real layout, in inches",
          description: "Sets how large accessories are drawn", defaultValue: 96, range: "12..2000", required: false, submitOnChange: true)
    // Off unless asked for (2026-12-30: "remove all sensor fields/buttons/stuff ... I don't need it yet"). Places and choices
    // already made are kept.
    input(name: "mapSensors", type: "bool", title: "Show sensors on the map",
          description: "A dot for each sensor, green while a train is over it and fading for 30 seconds after, and signals that follow them",
          defaultValue: false, submitOnChange: true)
    // Its own, not the trains' (2026-12-29: "I need a seperate dashboard for the layout map"); in 2.4.1 it went on theirs.
    input(name: "layoutMap", type: "bool", title: "Give the map a dashboard of its own",
          defaultValue: false, submitOnChange: true)
    if (settings.layoutMap) {
      Map found = dashboardsOnHub()
      if (found == null) {
        paragraph "The hub's dashboards could not be read just now. Logs has the reason."
      } else {
        List trains = chosenDashboards()
        input(name: "mapDashboard", type: "enum", title: "The map's dashboard",
              description: "Made or updated when you click Save or Done. Those chosen under Everything Else are not listed",
              options: [(newDashboard()): "+ Make a new one, named " + mapDashboardName()] + found.findAll { id, name -> !trains.contains(id.toString()) },
              defaultValue: newDashboard(), multiple: false, required: true)
      }
      (atomicState.dashboardResults ?: []).each { paragraph it.toString() }
    }
    String token = atomicState.accessToken
    if (token) {
      paragraph "<a href='/apps/api/" + app.id + "/map?access_token=" + token + "' target='_blank'><b>Open the map</b></a> " +
                "to name the tracks and add accessories and signals" + (settings.mapSensors ? ", and to place the sensors" : "") + ". On its dashboard the map can only be looked at."
    } else {
      paragraph "Turn on OAuth for Model Train Controller in Apps Code to use the map."
    }
  }
}

// Its tile needs a device to hang on. The contact sensor driver has the "tile" attribute and no commands, so nothing can
// be turned on through it and the owner has no other driver to install.
private void setUpMap() {
  def device = mapDevice()
  if (!settings.layoutMap) {
    if (device) {
      queueTileRemoval([device.id.toString()])
      deleteChildDevice(mapDeviceId())
      log.info "Layout map: taken off the dashboards"
    }
    return
  }
  if (!device) {
    device = addChildDevice("modelTrainController", "Model Train Controller Contact Sensor", mapDeviceId(),
                            [name: "Virtual - Layout Map", label: "Virtual - Layout Map", isComponent: false])
    log.info "Layout map: created its virtual device"
  }
  String token = atomicState.accessToken
  device.sendEvent(name: "tile", value: !token ? "Turn on OAuth for Model Train Controller in Apps Code" :
                   "<div style='position:absolute;top:0;left:0;right:0;bottom:0'><iframe src='/apps/api/" + app.id +
                   "/map?access_token=" + token + "&amp;v=" + (appVersion() + mapPicture()).hashCode() +
                   "' style='position:absolute;top:0;left:0;height:100%;width:100%;border:none'></iframe></div>")
}

private String mapDashboardName() {
  return "Layout Map"
}

private Map mapTile() {
  return [device: mapDevice().id.toString(), template: "attribute", templateExtra: "tile", map: true]
}

// The map's dashboard, made if need be, with the map on it; and the map taken off any other this app put it on, as 2.4.1
// did. A tile of the map the owner has added somewhere by hand is not on the app's list, and stays. Returns the dashboard's
// id, or null, and changes the list it is given of what is on each.
private String updateMapDashboard(Map added, List results) {
  if (!settings.layoutMap || !mapDevice()) return null
  String id = settings.mapDashboard ?: newDashboard()
  try {
    if (id == newDashboard()) {
      id = createDashboard(mapDashboardName())
      app.updateSetting("mapDashboard", [value: id, type: "enum"])
    }
    added[id] = addToDashboard(id, (added[id] ?: []) as List, results, [mapTile()])
  } catch (Exception e) {
    log.error "Could not put the layout map on its dashboard: ${e.message}"
    results << "Could not put the layout map on its dashboard: ${e.message}".toString()
    // Left where it was until it has somewhere else to be.
    return id == newDashboard() ? null : id
  }
  String name = tileName(mapTile())
  added.keySet().collect { it.toString() }.findAll { it != id && (added[it] as List).contains(name) }.each { other ->
    try {
      removeFromDashboard(other, [mapDevice().id.toString()], results)
      added[other] = (added[other] as List).findAll { it != name }
    } catch (Exception e) {
      log.warn "Could not take the layout map off dashboard ${other}: ${e.message}"
    }
  }
  return id
}

private List mapSections() {
  return (atomicState.mapSections ?: []) as List
}

// One dot for each real sensor: a sensor's Device 2 is somewhere else on the layout, unless it is Device 1 again.
private List mapDots(boolean master) {
  List dots = []
  sensorList().each { c ->
    def first = realSensor(c, 1)
    [1, 2].each { i ->
      def real = i == 1 ? first : realSensor(c, 2)
      if (!real || (i == 2 && first && first.id == real.id)) return
      Long seen = atomicState[sKey(c, "seen" + i)] as Long
      Long began = atomicState[sKey(c, "began" + i)] as Long
      dots << [id: c + "-" + i, mark: i == 1 ? c.toString() : c + "b", name: sSetting(c, "name" + i) ?: real.displayName,
               at: atomicState[sKey(c, "map" + i)], on: master && isClosed(real), ago: seen == null ? null : now() - seen,
               since: began == null ? null : now() - began]
    }
  }
  return dots
}

private String mapJson() {
  boolean master = masterIsOn()
  List tracks = trackList().findAll { trackSwitch(it) }
  List stretches = mapSections().collect { s ->
    Integer n = tracks.find { it.toString() == s.track?.toString() }
    Map next = n == null ? null : nextChange(n)
    [id: s.id, name: s.name, track: n, path: s.path, label: s.label, phase: n == null ? null : phase(n),
     left: next ? (next.at as Long) - now() : null, to: next?.to]
  }
  return groovy.json.JsonOutput.toJson([master: master, sensors: settings.mapSensors == true, dots: settings.mapSensors ? mapDots(master) : [], items: mapItemsNow(), inches: mapInches(), sections: stretches, hidden: mapHidden(),
                                       tracks: tracks.collect { [n: it, name: trackName(it), on: phase(it) == "running"] }])
}

private mapAnswer() {
  return render(status: 200, contentType: "application/json", data: mapJson())
}

private mapRefused(String why) {
  return render(status: 400, contentType: "text/plain", data: why)
}

def mapPage() {
  String picture = mapPictureNamed() ? mapPicture() : "layout.png"
  // The state is written into a script, where a name with a tag in it must not end the script.
  return render(status: 200, contentType: "text/html", data: mapHtml().replace("MAP_PICTURE", picture)
                .replace("TRACK_BLUE", trackBlue()).replace("MAP_STATE", mapJson().replace("<", "\\x3c")))
}

def mapState() {
  return mapAnswer()
}

// "1234,5678", or null if it is anything else or off the drawing. A sensor or signal may be a little way off it, beside
// the outermost track; the page keeps it closer than this does.
private List mapPoint(String text, int around = 0) {
  if (!(text ==~ /-?[0-9]{1,5},-?[0-9]{1,5}/)) return null
  List point = text.tokenize(",").collect { it as Integer }
  return point.any { it < -around || it > 10000 + around } ? null : point
}

// A sensor's dot let go somewhere on the drawing, or off it, which takes it off the map.
def mapPlace() {
  String id = params.id
  if (!(id ==~ /[0-9]{1,3}-[12]/)) return mapRefused("No such sensor")
  List parts = id.tokenize("-").collect { it as Integer }
  if (!sensorList().contains(parts[0])) return mapRefused("No such sensor")
  List point = null
  if (params.at) {
    point = mapPoint(params.at as String, 2500)
    if (point == null) return mapRefused("Not a place on the map")
  }
  atomicState[sKey(parts[0], "map" + parts[1])] = point
  return mapAnswer()
}

// Everything the owner puts on the map besides the names (2027-01-01, 2.4.19: a list of "graphics ... for addition to the
// layout map", which replaced the signals of 2.4.1 to 2.4.18): each kind with how many signal heads it has, a crossing
// gate counting as one. Their pictures, colours and sizes are the page's own.
// The traffic signals follow nothing, so they count as none: their button works them.
private Map mapKinds() {
  return [platform: 0, dwarf: 1, bridge: 2, prrbridge: 2, single: 1, gateman: 0, point: 0, billboard: 0, lightboard: 0,
          floodlight: 0, pole: 0, traffic: 0, gateleft: 1, gateright: 1, motor: 0, sound: 0, hornshed: 0, scent: 0, detector: 0]
}

private List mapItems() {
  return (atomicState.mapItems ?: []) as List
}

// How wide the drawing is on the real layout, which sets how large things are drawn on it ("the layout is 72in x 96in").
private BigDecimal mapInches() {
  def inches = settings.mapInches
  return inches != null && (inches as BigDecimal) > 0 ? inches as BigDecimal : 96.0
}

// Each has a virtual switch of its own: the hub's own driver, as on and off is all it does ("They all will be a virtual
// switch, on/off"). The app turns none of them on or off: the owner, a dashboard or a rule does.
private String mapItemDeviceId(id) {
  return "modelTrainController-" + app.id + "-item-" + id
}

private mapItemDevice(Map item) {
  return getChildDevice(mapItemDeviceId(item.id))
}

// The MTH traffic signals are a set of two, worked as one (2027-01-02: "if you can do a push button for the sequencing that
// would be best and a regular switch to just turn it on"). Their switch lights them, and a virtual button of their own
// moves them on a step. The page's STEPS says what each of the six steps shows.
private String mapButtonId(id) {
  return mapItemDeviceId(id) + "-next"
}

private mapButton(Map item) {
  return item.kind == "traffic" ? getChildDevice(mapButtonId(item.id)) : null
}

private String mapButtonName(String name) {
  return name + " Next"
}

private List mapItemDevices() {
  return mapItems().collectMany { [mapItemDevice(it), mapButton(it)] }.findAll { it }
}

// Whichever of its devices is not there.
private void addMapItemDevice(Map item) {
  if (!mapItemDevice(item)) {
    def device = addChildDevice("hubitat", "Virtual Switch", mapItemDeviceId(item.id), [name: item.name, label: item.name, isComponent: false])
    device.sendEvent(name: "switch", value: "off")
    log.info "Layout map: created the virtual switch ${item.name}"
  }
  if (item.kind != "traffic" || mapButton(item)) return
  String name = mapButtonName(item.name)
  def button = addChildDevice("hubitat", "Virtual Button", mapButtonId(item.id), [name: name, label: name, isComponent: false])
  button.sendEvent(name: "numberOfButtons", value: 1)
  log.info "Layout map: created the virtual button ${name}"
}

private void watchTrafficSignal(Map item) {
  if (item.kind != "traffic") return
  if (mapItemDevice(item)) subscribe(mapItemDevice(item), "switch", "trafficSwitched")
  if (mapButton(item)) subscribe(mapButton(item), "pushed", "trafficPushed")
}

// Turned on, they begin at the first step.
def trafficSwitched(evt) {
  String id = evt.deviceId.toString()
  Map item = mapItems().find { it.kind == "traffic" && mapItemDevice(it)?.id?.toString() == id }
  if (item && evt.value == "on") atomicState["mapStep" + item.id] = 1
}

// A press while they are off does nothing.
def trafficPushed(evt) {
  String id = evt.deviceId.toString()
  Map item = mapItems().find { mapButton(it)?.id?.toString() == id }
  if (!item || mapItemDevice(item)?.currentValue("switch") != "on") return
  atomicState["mapStep" + item.id] = mapStep(item) % 6 + 1
  if (settings.logEnable) log.debug "Layout map: ${item.name} is at step ${mapStep(item)}"
}

private int mapStep(Map item) {
  return (atomicState["mapStep" + item.id] ?: 1) as int
}

// One deleted on its own page is made again, as its picture is still on the map.
private void setUpMapItems() {
  if (atomicState.mapSignals != null) atomicState.mapSignals = null
  // Before 2.4.21 each of the set was placed by itself, and could follow a track.
  if (mapItems().any { it.kind == "traffic" && it.follows }) {
    atomicState.mapItems = mapItems().collect { it.kind == "traffic" ? it.findAll { key, value -> !(key in ["follows", "red", "yellow", "len", "wid"]) } : it }
  }
  mapItems().each { addMapItemDevice(it) }
  mapItems().each { watchTrafficSignal(it) }
}

// The dashboards are brought up to date a little later, once for several things added one after another.
private void mapItemsChanged() {
  if (chosenDashboards()) runIn(5, "updateDashboards")
}

// As sent to the page: what is saved, whether its switch is on, and for how long it has been so, which is how a signal
// that follows a Control Point knows when the train came and went.
private List mapItemsNow() {
  return mapItems().collect { item ->
    def device = mapItemDevice(item)
    boolean on = device?.currentValue("switch") == "on"
    Long changed = device?.currentState("switch")?.date?.time
    Long age = changed == null ? null : Math.max(0L, now() - changed)
    Map shown = item + [on: on, ago: on ? 0 : age, since: on ? age : null]
    item.kind == "traffic" ? shown + [step: on ? mapStep(item) : 0] : shown
  }
}

// How long the signals that follow a sensor (its dot's id) take to clear, in milliseconds: a trigger within that time is
// the same train still going by, not another one.
private long mapClearing(String dot) {
  List following = mapItems().findAll { (it.follows ?: []).contains(dot) }
  return 1000L * ((following.collect { (it.red as Integer) + (it.yellow as Integer) }.max() ?: 20) as Integer)
}

// Something followed is gone: whatever followed it goes back to its own switch.
private void mapUnfollow(Closure gone) {
  if (!mapItems().any { it.follows }) return
  atomicState.mapItems = mapItems().collect { item ->
    item.follows ? item + [follows: item.follows.collect { it && gone(it) ? null : it }] : item
  }
}

private void mapForgetSensor(int c) {
  mapUnfollow { it.startsWith(c + "-") }
}

// What a head may follow: a track (t3), a Control Point on the map (p7) or a sensor's dot (2-1).
private boolean mapFollowable(String what) {
  if (what ==~ /t[0-9]{1,3}/) return trackList().contains(what.substring(1) as Integer)
  if (what ==~ /p[0-9]{1,4}/) return mapItems().any { it.kind == "point" && ("p" + it.id) == what }
  return what ==~ /[0-9]{1,3}-[12]/ && sensorList().contains(what.tokenize("-")[0] as Integer)
}

private BigDecimal mapSize(String text) {
  if (!(text ==~ /[0-9]{1,3}(\.[0-9]{1,4})?/)) return null
  BigDecimal inches = text as BigDecimal
  return inches > 0 && inches <= 100 ? inches : null
}

// A new one, or one already there moved, changed or deleted. What is not sent stays as it was.
def mapItem() {
  List items = mapItems().collect { it }
  String id = params.id
  Map old = id ? items.find { it.id.toString() == id } : null
  if (id && !old) return mapRefused("That is no longer on the map")
  if (old && params.off) return mapItemDeleted(old)
  String kind = old ? old.kind : params.kind
  if (!mapKinds().containsKey(kind)) return mapRefused("No such kind of accessory")
  String name = params.name == null ? old?.name : params.name.toString().trim().take(60)
  if (!name) return mapRefused("Give it a name")
  if (items.any { it.id.toString() != id && it.name.equalsIgnoreCase(name) }) return mapRefused("There is already one named " + name)
  List point = params.at ? mapPoint(params.at as String, 2500) : old?.at as List
  if (point == null) return mapRefused("Not a place on the map")
  if (params.turn && !(params.turn ==~ /[0-9]{1,3}/)) return mapRefused("Not a turn")
  if ([params.len, params.wid].any { it && mapSize(it as String) == null }) return mapRefused("Not a size in inches")
  if ([params.red, params.yellow].any { it && !(it ==~ /[0-9]{1,3}/) }) return mapRefused("Not a number of seconds")
  List follows = old?.follows as List
  if (params.follows) {
    follows = params.follows.toString().tokenize(",").collect { it == "-" ? null : it }
    if (follows.size() != mapKinds()[kind]) return mapRefused("Not one for each head")
    if (follows.any { it && !mapFollowable(it) }) return mapRefused("What it follows is no longer there")
  }
  if (!old && items.size() >= 150) return mapRefused("The map holds 150 accessories")
  int next = 1
  items.each { next = Math.max(next, (it.id as Integer) + 1) }
  Map changed = [id: old ? old.id : next, kind: kind, name: name, at: point,
                 turn: params.turn ? (params.turn as Integer) % 360 : (old?.turn ?: 0) as Integer]
  def length = params.len ? mapSize(params.len as String) : old?.len
  def width = params.wid ? mapSize(params.wid as String) : old?.wid
  if (length && width) changed = changed + [len: length, wid: width]
  if (follows) {
    changed.follows = follows
    changed.red = (params.red ?: old?.red ?: 10) as Integer
    changed.yellow = (params.yellow ?: old?.yellow ?: 0) as Integer
  }
  try {
    // First, so that nothing is ever on the map without its switch.
    if (!old) {
      addMapItemDevice(changed)
      watchTrafficSignal(changed)
    } else if (old.name != name) {
      def device = mapItemDevice(old)
      if (device) {
        device.setLabel(name)
        matchName(device, name)
      }
      def button = mapButton(old)
      if (button) {
        button.setLabel(mapButtonName(name))
        matchName(button, mapButtonName(name))
      }
      log.info "Layout map: ${old.name} is now ${name}"
    }
  } catch (Exception e) {
    log.error "Layout map: the virtual switch for ${name} could not be made or renamed: ${e.message}"
    // One of the two made, and not the other, must not be left behind.
    if (!old && mapItemDevice(changed)) deleteChildDevice(mapItemDeviceId(changed.id))
    return mapRefused("The hub could not make or rename its virtual switch: " + e.message)
  }
  atomicState.mapItems = old ? items.collect { it.id.toString() == id ? changed : it } : items + [changed]
  if (!old || old.name != name) mapItemsChanged()
  return mapAnswer()
}

// Off the map and its device with it ("if I delete one from the layout map the device needs to be deleted"), its tiles
// taken off every dashboard.
private mapItemDeleted(Map item) {
  for (device in [mapButton(item), mapItemDevice(item)].findAll { it }) {
    String deviceId = device.id.toString()
    try {
      deleteChildDevice(device.deviceNetworkId)
    } catch (Exception e) {
      log.error "Layout map: ${item.name} could not be deleted: ${e.message}"
      return mapRefused("The hub could not delete its virtual switch: " + e.message)
    }
    queueTileRemoval([deviceId])
  }
  atomicState.mapItems = mapItems().findAll { it.id != item.id }
  atomicState["mapStep" + item.id] = null
  mapUnfollow { it == "p" + item.id }
  log.info "Layout map: deleted ${item.name} and its virtual switch"
  return mapAnswer()
}

// A new stretch of track, or a new name or track for one already there, which keeps its path if none is sent.
def mapName() {
  List stretches = mapSections().collect { it }
  String id = params.id
  Map old = id ? stretches.find { it.id.toString() == id } : null
  if (id && !old) return mapRefused("No such stretch of track")
  String name = params.name?.trim()
  if (!name) return mapRefused("Give it a name")
  String path = params.path ?: old?.path
  List points = (path ?: "").tokenize(" ")
  if (points.size() < 2 || points.size() > 200 || points.any { mapPoint(it) == null }) return mapRefused("No path along the track")
  if (!old && stretches.size() >= 100) return mapRefused("The map holds 100 stretches of track")
  Integer track = trackList().find { it.toString() == params.track }
  int next = 1
  stretches.each { next = Math.max(next, (it.id as Integer) + 1) }
  Map changed = [id: old ? old.id : next, name: name.take(60), track: track, path: path]
  if (old?.label) changed.label = old.label
  atomicState.mapSections = old ? stretches.collect { it.id.toString() == id ? changed : it } : stretches + [changed]
  log.info "Layout map: ${changed.name} ${old ? 'changed' : 'added'}"
  return mapAnswer()
}

// A name moved away from the middle of its stretch of track (2026-12-30: "I need to be able to move the displayed label"),
// or, with no place sent, put back there.
def mapLabel() {
  if (!mapSections().any { it.id.toString() == params.id }) return mapRefused("No such stretch of track")
  List point = params.at ? mapPoint(params.at as String, 2500) : null
  if (params.at && point == null) return mapRefused("Not a place on the map")
  atomicState.mapSections = mapSections().collect {
    it.id.toString() == params.id ? it.findAll { k, v -> k != "label" } + (point ? [label: point] : [:]) : it
  }
  return mapAnswer()
}

// What the map leaves out: "labels", "names" (the accessories') and kinds of accessory (2026-12-30: "a checkbox to display labels, & signals by type").
// Kept here rather than in the browser, so that the map's page and its dashboard always show the same.
private List mapHidden() {
  return (atomicState.mapHidden ?: []) as List
}

def mapShow() {
  String what = params.what
  if (!(what in ["labels", "names"]) && !mapKinds().containsKey(what)) return mapRefused("Nothing of that kind on the map")
  atomicState.mapHidden = mapHidden().findAll { it != what } + (params.on == "1" ? [] : [what])
  return mapAnswer()
}

def mapForget() {
  atomicState.mapSections = mapSections().findAll { it.id.toString() != params.id }
  return mapAnswer()
}

// In two parts, as one piece of text in Groovy can be no longer than 65,535 bytes (2.4.19).
private String mapHtml() {
  return mapHtmlTop() + mapHtmlRest()
}

private String mapHtmlTop() {
  return '''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Layout Map</title>
<style>
  * { box-sizing: border-box; }
  /* A dispatcher's panel: white track on black (the owner, 2026-12-30), with the lettering larger to match. */
  html, body { height: 100%; margin: 0; overflow: hidden; background: #000; color: #f1f3f5; color-scheme: dark;
               font-family: Roboto, Arial, sans-serif; font-size: 18px; }
  body { display: flex; flex-direction: column; }
  [hidden] { display: none !important; }
  #bar, #form, #itemform, #tray { flex: none; display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; padding: 8px;
                       margin: 0; background: #1a1d22; border-bottom: 1px solid #434a54; }
  button, input, select { font: inherit; min-height: 40px; padding: 4px 12px; border: 1px solid #7b8593;
                          border-radius: 6px; background: #2a2f37; color: #f1f3f5; }
  button { cursor: pointer; }
  button[aria-pressed=true], button.main { background: #1f66b8; border-color: #6aa9ee; color: #fff; }
  :focus-visible { outline: 3px solid #7cb8ff; outline-offset: 2px; }
  #hint { flex: 1 1 200px; }
  /* A dashboard's tile is small, and the boxes now many (2027-01-01), so there they wait behind a button. */
  #more { flex: none; align-self: flex-start; min-height: 32px; margin: 4px; padding: 2px 10px; font-size: 15px; }
  #show { flex: none; font-size: 16px; display: flex; flex-wrap: wrap; gap: 0 18px; padding: 4px 10px; margin: 0; border: 0; }
  #show label { display: inline-flex; align-items: center; gap: 7px; min-height: 32px; cursor: pointer; }
  #show input { width: 20px; height: 20px; min-height: 0; margin: 0; accent-color: #4c9bf0; cursor: pointer; }
  #room { flex: 1 1 0; min-height: 0; position: relative; }
  #stage { position: absolute; }
  #picture, #board { position: absolute; left: 0; top: 0; width: 100%; height: 100%; }
  /* The owner's drawing is only read, unless the browser will not let it be. */
  #picture { visibility: hidden; user-select: none; -webkit-user-drag: none; }
  #picture.plain { visibility: visible; filter: invert(1); }
  .naming #stage { cursor: crosshair; }
  .label { position: absolute; transform: translate(-50%, -50%); padding: 3px 10px; border: 0; border-radius: 6px;
           min-height: 0; color: #fff; text-align: center; font-weight: 500; line-height: 1.25; white-space: nowrap;
           font-variant-numeric: tabular-nums; pointer-events: none; box-shadow: 0 0 0 3px #000; }
  .own .label { pointer-events: auto; }
  .naming .label { pointer-events: none; opacity: .5; }
  .own:not(.naming) .label { cursor: grab; touch-action: none; }
  .dot { position: absolute; transform: translate(-50%, -50%); padding: 0; min-height: 0; border-radius: 50%;
         border: 2px solid #fff; font-weight: 700; line-height: 1; cursor: default; box-shadow: 0 0 0 2px #000; }
  .naming .dot { pointer-events: none; }
  .moving .dot { cursor: grab; touch-action: none; }
  .dot.last { border-color: #fb923c; border-width: 3px; }
  .dot.on { box-shadow: 0 0 0 5px rgba(74, 222, 128, .55); }
  #tray { min-height: 60px; border-top: 1px solid #434a54; border-bottom: 0; }
  #tray .dot { position: static; transform: none; flex: none; }
  #tray span { display: inline-flex; align-items: center; gap: 6px; }
  /* A signal lies the way its owner turned it. */
  .signal { position: absolute; padding: 0; min-height: 0; border: 0; border-radius: 3px; background: none; cursor: default; }
  .signal svg { display: block; width: 100%; height: 100%; pointer-events: none; }
  /* Not dimmed: a signal half lit looks out (2026-12-30: "the signals are colored very dark"). */
  .naming .signal { pointer-events: none; }
  /* Small ones can be taken hold of a little way round them. */
  .signal::after { content: ""; position: absolute; inset: var(--reach); }
  .own .signal { cursor: grab; touch-action: none; }
  .signal svg { overflow: visible; }
  .signal.on svg { filter: drop-shadow(0 0 2px #4ade80) drop-shadow(0 0 5px #4ade80); }
  #sample { display: inline-flex; align-items: center; }
  #sample .signal { position: relative; flex: none; }
  .itemname { position: absolute; transform: translateX(-50%); padding: 0 4px; border-radius: 4px; background: rgba(0, 0, 0, .72);
              color: #f1f3f5; line-height: 1.25; white-space: nowrap; pointer-events: none; }
  #itemform input[type=number] { width: 92px; }
  #itemform b { flex: 1 0 100%; font-weight: 500; }
  #following, #times { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; }
  .signal.chosen { outline: 3px solid #7cb8ff; outline-offset: 2px; }
  #tray b { flex: 1 0 100%; font-weight: 500; }
  /* How far out things may be put, shown while they are being placed. */
  #edge { position: absolute; border: 2px dashed #7b8593; border-radius: 8px; pointer-events: none; }
  body:not(.moving):not(.lifting) #edge { display: none; }
  .end { position: absolute; width: 18px; height: 18px; transform: translate(-50%, -50%); border-radius: 50%;
         background: #a21caf; border: 2px solid #fff; pointer-events: none; }
  #news { flex: none; min-height: 30px; padding: 3px 10px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .end.first { width: 24px; height: 24px; background: #16a34a; }
  button:disabled { opacity: .45; cursor: default; }
  #missing { padding: 20px; }
</style>
</head>
<body>
<div id="bar" hidden>
  <button id="move" type="button"></button>
  <button id="nameit" type="button">Name a track</button>
  <label id="adding">Add <select id="kind"></select></label>
  <span id="sample"></span>
  <button id="done" class="main" type="button">Done placing</button>
  <span id="hint" role="status"></span>
</div>
<form id="form" hidden>
  <label>Track <select id="which"></select></label>
  <label>Name <input id="title" maxlength="60" autocomplete="off"></label>
  <label>Its color follows <select id="track"></select></label>
  <button class="main" type="submit">Save</button>
  <button id="undo" type="button">Undo last point</button>
  <button id="remove" type="button">Remove this name</button>
  <button id="cancel" type="button">Cancel</button>
</form>
<form id="itemform" hidden>
  <b id="itemkind"></b>
  <label>Name <input id="itemname" maxlength="60" autocomplete="off" required></label>
  <span><button id="turnleft" type="button">Turn left</button> <button id="turnright" type="button">Turn right</button></span>
  <span>Size <input id="len" type="number" min="0.01" max="100" step="any" required aria-label="Length in inches"> by
    <input id="wid" type="number" min="0.01" max="100" step="any" required aria-label="Width in inches"> inches <small id="sizenote"></small></span>
  <span id="following">
    <label><span id="head0"></span> <select id="from0"></select></label>
    <label id="second">Right head follows <select id="from1"></select></label>
    <span id="times">
      <label id="yellowlabel"><span id="yellowsays"></span> <input id="yellow" type="number" min="0" max="999" required> seconds</label>
      <label id="redlabel"><span id="redsays"></span> <input id="red" type="number" min="1" max="999" required> seconds after</label>
    </span>
  </span>
  <button class="main" type="submit">Save</button>
  <button id="itemdelete" type="button">Delete</button>
  <button id="itemcancel" type="button">Cancel</button>
</form>
<button id="more" type="button" aria-expanded="false" hidden>Show or hide</button>
<fieldset id="show" aria-label="Show on the map"></fieldset>
<div id="room"><div id="stage">
  <img id="picture" alt="Drawing of the train layout" draggable="false">
  <canvas id="board" aria-hidden="true"></canvas>
  <div id="edge"></div>
  <div id="marks"></div>
</div><p id="missing" hidden>The drawing MAP_PICTURE could not be shown. Upload it to the hub under Settings, File Manager,
  with exactly that name, or change the name in the app under Layout Map.</p></div>
<div id="news"></div>
<div id="tray" hidden></div>
<script>
  var state = MAP_STATE;
  var received = Date.now(), asked = Date.now();
  var FADE = 30000;
  var ALL = 10000;
  // Room round the drawing for signals and sensors beside its outermost track (2026-12-29: "on the outside of the outer
  // track within 6 inches"). A part of the drawing's width: over 7 inches on the owner's, which is 96 inches across.
  var MARGIN = 0.08;
  // Changes are made on the map's own page and never on a dashboard, where a touch in passing would move things.
  var own = window.self === window.top;
  var mode = "";
  var ends = [], ways = [], route = null, editing = null, piece = null, dragging = null, failed = "";
  var newsUntil = 0, changes = 0, grid = null;
  function $(id) { return document.getElementById(id); }
  var picture = $("picture"), stage = $("stage"), marks = $("marks"), tray = $("tray");

  // --- The accessories and signals
  // Each kind's name, its box under the title, its colour, its length and width on the layout in inches, and how it is
  // drawn: seen from above as its footprint, but signals with their heads and lamps, and gates with their arms (the owner,
  // 2027-01-01). Sizes are as sold where one is published; those marked guess are not, and any can be changed on the map.
  // Drawing is in inches from the middle. over is how far it reaches past its footprint: left, up, right, down.
  var WHITE = "#ffffff", AMBER = "#ffbf00", ORANGE = "#ff8c1a";
  var KINDS = {
    platform: { name: "Station platform, dual, end to end", box: "Platforms", short: "Station Platform", colour: "#9b4dff", len: 24, wid: 3.375,
      art: function (l, w, c) { return rect(-l / 2, -w / 2, l / 2, w, c) + rect(0, -w / 2, l / 2, w, c); } },
    dwarf: { name: "Dwarf signal, red and green", box: "Dwarfs", short: "Dwarf Signal", colour: WHITE, len: 1.75, wid: 1.75, heads: [[0, 0]], type: "two", over: [0, 1, 0, 1] },
    bridge: { name: "Signal bridge, dual, red and green", box: "Dual bridges", short: "Signal Bridge", colour: WHITE, len: 10.25, wid: 3.25, span: true, heads: [[-0.22, 0], [0.22, 0]], type: "two" },
    prrbridge: { name: "Signal bridge, dual, Pennsylvania heads", box: "PRR bridges", short: "PRR Signal Bridge", colour: WHITE, len: 10.25, wid: 3.25, span: true, heads: [[-0.22, 0], [0.22, 0]], type: "round", over: [0, 1, 0, 1] },
    single: { name: "Signal bridge, single (6-83173)", box: "Single bridges", short: "Single Signal Bridge", colour: WHITE, len: 4.5, wid: 3.25, span: true, heads: [[0, 0]], type: "two" },
    gateleft: { name: "Crossing gate and signal, left-hand arm (6-62162)", box: "Left gates", short: "Crossing Gate Left", colour: WHITE, len: 3, wid: 3, guess: true, heads: [[0, 0]], gate: -1, over: [6, 4.5, 0, 0] },
    gateright: { name: "Crossing gate and signal, right-hand arm (6-62162)", box: "Right gates", short: "Crossing Gate Right", colour: WHITE, len: 3, wid: 3, guess: true, heads: [[0, 0]], gate: 1, over: [0, 4.5, 6, 0] },
    // The set of two, worked as one: a footprint at each end of its length, head 1 on the left and head 2 on the right.
    traffic: { name: "Traffic signals, MTH, set of two", box: "Traffic signals", short: "Traffic Signals", colour: "#40e0d0", len: 5, wid: 1.5, road: true,
      heads: [[0, -3.3], [0, -3.3]], type: "three", over: [0, 5, 0, 0], note: "(the first spreads the pair apart; the second, each base, is an estimate)",
      art: function (l, w, c) {
        return [-1, 1].map(function (side) {
          var x = side * (l - w) / 2;
          return "<path d='M" + x + " 0V-2' stroke='" + c + "' stroke-width='0.4'/>" + rect(x - w / 2, -w / 2, w, w, c) +
            "<text x='" + x + "' y='" + w * 0.28 + "' font-size='" + w * 0.8 + "' text-anchor='middle' fill='#000' font-weight='700'>" + (side < 0 ? 1 : 2) + "</text>";
        }).join("");
      } },
    gateman: { name: "Automatic Gateman", box: "Gatemen", short: "Gateman", colour: "#22c55e", len: 7, wid: 5.75 },
    point: { name: "Control Point, reed switch", box: "Control Points", short: "Control Point", colour: "#fde047", len: 0.5512, wid: 0.0787, least: 4, round: true },
    motor: { name: "Switch motor", box: "Switch motors", short: "Switch Motor", colour: "#c0c0c0", len: 2.5, wid: 1, guess: true },
    billboard: { name: "Billboard, plain plastic", box: "Billboards", short: "Billboard", colour: "#3b82f6", len: 5.75, wid: 0.875 },
    lightboard: { name: "Billboard with light (6-2307)", box: "Lighted billboards", short: "Lighted Billboard", colour: AMBER, len: 5.75, wid: 0.875 },
    floodlight: { name: "Floodlight tower", box: "Floodlights", short: "Floodlight Tower", colour: AMBER, len: 3, wid: 3, guess: true,
      art: function (l, w, c) {
        return rect(-l / 2, -w / 2, l, w, c) + "<path d='M" + [-l / 2, -w / 2].join(" ") + "L" + [l / 2, w / 2].join(" ") + "M" + [l / 2, -w / 2].join(" ") +
          "L" + [-l / 2, w / 2].join(" ") + "' stroke='#000' stroke-width='0.2'/>";
      } },
    pole: { name: "Light, single, extended pole (6-2429240)", box: "Pole lights", short: "Pole Light", colour: AMBER, len: 1, wid: 1, guess: true, round: true },
    hornshed: { name: "Diesel horn shed (6-2127)", box: "Horn sheds", short: "Horn Shed", colour: ORANGE, len: 6, wid: 6 },
    sound: { name: "Sound player", box: "Sound players", short: "Sound Player", colour: ORANGE, len: 2, wid: 1 },
    detector: { name: "Defect detector (6-1929100)", box: "Defect detectors", short: "Defect Detector", colour: ORANGE, len: 5, wid: 5, guess: true },
    scent: { name: "Scent burner", box: "Scent burners", short: "Scent Burner", colour: "#8f959d", len: 1, wid: 1, round: true }
  };
  // The Pennsylvania's three lamps in a row stand for the colours: the way each row runs from the head's middle lamp.
  var ROWS = { r: [1, 0], y: [0.707, -0.707], g: [0, 1] };
  var SAYS = { r: "red", y: "yellow", g: "green", n: "dark" }, ROUNDSAYS = { r: "horizontal", y: "45 degrees", g: "vertical" };
  // What the traffic signals' heads 1 and 2 show at each press of their button (the owner, 2027-01-02): 0 is off, both dark,
  // and after the sixth comes the first again. One goes from green to yellow to red, then the other takes its turn.
  var STEPS = ["nn", "gr", "yr", "ry", "rg", "ry", "yr"];
  var LAMPS = { r: "#ef4444", y: "#facc15", g: "#22c55e" };

  function rect(x, y, w, h, colour) {
    return "<rect x='" + x + "' y='" + y + "' width='" + w + "' height='" + h + "' rx='" + Math.min(w, h) * 0.08 + "' fill='" + colour + "' stroke='#000' stroke-width='0.15'/>";
  }

  // One head, its middle at x, y: shows is r, y or g, or null for every lamp lit.
  function headArt(kind, x, y, shows, head) {
    var art, lamps, round = kind.type === "round", size = round ? 0.42 : 0.56;
    if (round) {
      art = "<circle cx='" + x + "' cy='" + y + "' r='2' fill='#111' stroke='" + kind.colour + "' stroke-width='0.2'/>";
      lamps = [[0, 0, "ryg"]];
      Object.keys(ROWS).forEach(function (row) {
        [1.3, -1.3].forEach(function (far) { lamps.push([ROWS[row][0] * far, ROWS[row][1] * far, row]); });
      });
    } else {
      var three = kind.type === "three", tall = three ? 4.5 : 3.1;
      art = "<rect x='" + (x - 0.85) + "' y='" + (y - tall / 2) + "' width='1.7' height='" + tall + "' rx='0.5' fill='#111' stroke='" + kind.colour + "' stroke-width='0.2'/>";
      lamps = three ? [[0, -1.4, "r"], [0, 0, "y"], [0, 1.4, "g"]] : [[0, -0.72, "g"], [0, 0.72, "r"]];
    }
    return art + lamps.map(function (lamp) {
      var lit = !shows || lamp[2].indexOf(shows) >= 0;
      return "<circle cx='" + (x + lamp[0]) + "' cy='" + (y + lamp[1]) + "' r='" + (round && !lit ? 0.28 : size) + "' data-lit='" + (lit ? lamp[2] + head : "") +
        "' fill='" + (lit ? round ? "#fff" : LAMPS[lamp[2]] : "#3f4650") + "'/>";
    }).join("");
  }

  // The arm lies across the road or stands straight up, with its two lamps steady red or dark ("They do not have to move,
  // just either way is fine. The signals can come on as steady red").
  function gateArt(side, down) {
    var x = side * 0.9, y = 0.9, far = 6.35, to = down ? (x + side * far) + " " + y : x + " " + (y - far), line = "<path d='M" + x + " " + y + "L" + to + "' ";
    return line + "stroke='#000' stroke-width='0.95'/>" + line + "stroke='#fff' stroke-width='0.65'/>" +
      line + "stroke='#dc2626' stroke-width='0.65' stroke-dasharray='0.8 0.8' data-arm='" + (down ? "down" : "up") + "'/>" +
      "<rect x='-1.3' y='-1.2' width='2.6' height='1.2' rx='0.5' fill='#111'/>" + [-0.7, 0.7].map(function (at) {
        return "<circle cx='" + at + "' cy='-0.6' r='0.48' data-lit='" + (down ? "r0" : "") + "' fill='" + (down ? LAMPS.r : "#3f4650") + "'/>";
      }).join("");
  }

  function kindArt(kind, l, w, shows) {
    var c = kind.colour, art;
    if (kind.span) {
      // Two feet and the bridge between them, open so that the track shows through.
      var foot = Math.min(1.2, l / 5);
      art = [-w / 2 + 0.2, w / 2 - 0.2].map(function (y) {
        var line = "<path d='M" + -l / 2 + " " + y + "H" + l / 2 + "' stroke='";
        return line + "#000' stroke-width='0.7'/>" + line + c + "' stroke-width='0.35'/>";
      }).join("") + rect(-l / 2, -w / 2, foot, w, c) + rect(l / 2 - foot, -w / 2, foot, w, c);
    } else if (kind.art) {
      art = kind.art(l, w, c);
    } else if (kind.round) {
      art = "<rect x='" + -l / 2 + "' y='" + -w / 2 + "' width='" + l + "' height='" + w + "' rx='" + Math.min(l, w) / 2 + "' fill='" + c +
        "' stroke='#000' stroke-width='" + Math.min(0.15, w / 5) + "'/>";
    } else {
      art = rect(-l / 2, -w / 2, l, w, c);
    }
    if (kind.gate) return art + gateArt(kind.gate, !shows || shows[0] === "r");
    return art + (kind.heads || []).map(function (at, head) {
      return headArt(kind, kind.road ? (head ? 1 : -1) * (l - w) / 2 : at[0] * l, at[1], shows && shows[head], head);
    }).join("");
  }

  function dotOf(id) { return state.dots.filter(function (dot) { return dot.id === id; })[0]; }

  // What a head follows, as a sensor is: on, how long ago it was, and how long it has been. A track has no after.
  function source(id) {
    if (!id) return null;
    if (id.charAt(0) === "t") return state.tracks.filter(function (one) { return "t" + one.n === id; })[0] || null;
    if (id.charAt(0) === "p") return state.items.filter(function (one) { return "p" + one.id === id; })[0] || null;
    return dotOf(id) || null;
  }

  // What one head shows: r, y or g. Its own switch on is red, whatever it follows. Otherwise it goes red for the
  // train and back to green, the Pennsylvania's through its yellow. A gate is down for r.
  // The traffic signals go by their own button alone.
  function aspect(item, head) {
    var kind = KINDS[item.kind], from = source(item.follows && item.follows[head]);
    if (kind.road) return STEPS[item.step || 0].charAt(head);
    if (item.on) return "r";
    if (!from) return "g";
    // With the master off nothing is watched: the railroad's say stop, and a gate is up.
    if (!state.master) return kind.gate ? "g" : "r";
    if (!from.on && from.ago == null) return "g";
    var gone = Date.now() - received, age = from.on ? 0 : from.ago + gone;
    var red = item.red * 1000, yellow = hasYellow(kind) ? item.yellow * 1000 : 0;
    if (age >= red + yellow) return "g";
    return age < red ? "r" : "y";
  }

  function hasYellow(kind) { return kind.type === "round"; }
  function perInch() { return stage.clientWidth / state.inches; }

  // shows is what each head shows, or null for every lamp lit, as while one is being added.
  function itemButton(item, key, shows) {
    var kind = KINDS[item.kind], l = item.len || kind.len, w = item.wid || kind.wid, px = perInch(), button = document.createElement("button");
    var says = (item.name ? item.name + ", " : "") + kind.name + (!item.id ? "" : kind.gate ? shows && shows[0] === "r" ? ": down" : ": up" :
      kind.heads ? ": " + (shows || []).map(function (a) { return (kind.type === "round" ? ROUNDSAYS : SAYS)[a]; }).join(" and ") : item.on ? ": on" : ": off");
    // A reed switch is thinner than a line at this scale, so it is never drawn smaller than can be seen.
    var wide = Math.max(l * px, kind.least ? 14 : 0), high = Math.max(w * px, kind.least || 0);
    button.type = "button";
    button.className = "signal" + (item.on && !kind.heads ? " on" : "");
    button.dataset.key = key;
    button.dataset.kind = item.kind;
    button.title = says;
    button.setAttribute("aria-label", says);
    button.style.width = wide + "px";
    button.style.height = high + "px";
    button.style.setProperty("--reach", -Math.max(0, (26 - Math.min(wide, high)) / 2) + "px");
    button.innerHTML = "<svg viewBox='" + [-l / 2, -w / 2, l, w].join(" ") + "' preserveAspectRatio='none' aria-hidden='true' fill='none'>" + kindArt(kind, l, w, shows) + "</svg>";
    if (item.turn != null) button.style.transform = "translate(-50%, -50%) rotate(" + item.turn + "deg)";
    return button;
  }

  // Those on the map, with the one being added or changed as it is on the form. The largest go first, so that a small one
  // on top of it can still be taken hold of.
  function itemsShown() {
    var list = state.items.filter(function (item) { return KINDS[item.kind] && !(piece && piece.id === item.id); }).concat(piece ? [piece] : []);
    function area(item) { var kind = KINDS[item.kind]; return (item.len || kind.len) * (item.wid || kind.wid); }
    return list.sort(function (a, b) { return area(b) - area(a); });
  }

  function drawItems() {
    itemsShown().forEach(function (item) {
      if (item !== piece && hidden(item.kind)) return;
      var heads = KINDS[item.kind].heads || [], button = itemButton(item, "item" + (item.id || "new"),
        item.id ? heads.map(function (at, head) { return aspect(item, head); }) : null);
      function put(at) { putItem(item, at); }
      if (item === piece) button.className += " chosen";
      if (own) {
        if (!mode) button.title += ". Drag to move it, or click to change or delete it";
        button.onpointerdown = function (event) { lift(event, button, put, function () { if (!mode) editItem(item); }, true); };
        button.onclick = function (event) { if (!mode && !event.detail) editItem(item); };
        button.onkeydown = function (event) {
          if (event.key === "Delete") put(null);
          else nudge(event, item.at, put, true);
        };
      }
      place(button, item.at[0], item.at[1]);
      marks.appendChild(button);
    });
  }

  // Under each, clear of it however it is turned.
  function drawItemNames() {
    if (hidden("names")) return;
    itemsShown().forEach(function (item) {
      if (item !== piece && hidden(item.kind) || !item.name) return;
      var kind = KINDS[item.kind], a = (item.turn || 0) * Math.PI / 180, label = document.createElement("div");
      var half = (Math.abs((item.len || kind.len) * Math.sin(a)) + Math.abs((item.wid || kind.wid) * Math.cos(a))) / 2 * perInch();
      label.className = "itemname";
      label.textContent = item.name;
      label.style.fontSize = Math.max(11, Math.min(16, stage.clientWidth * 0.013)) + "px";
      label.style.marginTop = Math.max(5, half) + (kind.type === "round" || kind.type === "two" ? 6 : 2) + "px";
      place(label, item.at[0], item.at[1]);
      marks.appendChild(label);
    });
  }

  // --- What is shown: a box for the names, and one for each kind of thing there is on the map

  var BOXES = { labels: "Track names", names: "Accessory names" };

  function hidden(what) { return state.hidden.indexOf(what) >= 0; }

  function show(what, on) {
    state.hidden = state.hidden.filter(function (other) { return other !== what; }).concat(on ? [] : [what]);
    draw();
    return ask("/show", "POST", "&what=" + what + "&on=" + (on ? 1 : 0)).catch(trouble);
  }

  function drawBoxes() {
    var there = ["labels"].concat(state.items.length ? ["names"] : []).concat(Object.keys(KINDS).filter(function (kind) {
      return state.items.some(function (item) { return item.kind === kind; });
    })), box = $("show");
    if (box.dataset.has !== there.join()) {
      box.dataset.has = there.join();
      box.textContent = "";
      there.forEach(function (what) {
        var label = document.createElement("label"), tick = document.createElement("input");
        tick.type = "checkbox";
        label.title = KINDS[what] ? KINDS[what].name : BOXES[what];
        tick.dataset.what = what;
        tick.onchange = function () { show(what, tick.checked); };
        label.appendChild(tick);
        label.appendChild(document.createTextNode(KINDS[what] ? KINDS[what].box : BOXES[what]));
        box.appendChild(label);
      });
      // The row may now be taller or shorter, which changes the room left for the map.
      setTimeout(fit, 0);
    }
    Array.prototype.forEach.call(box.querySelectorAll("input"), function (tick) { tick.checked = !hidden(tick.dataset.what); });
  }

  // --- Adding, moving and changing one

  // The one chosen from the list, beside it at the size it will be on the map, to drag from there.
  function drawSample() {
    var name = $("kind").value, sample = $("sample"), kind = KINDS[name], key = name + Math.round(perInch() * 100);
    if (sample.dataset.has === key) return;
    sample.dataset.has = key;
    sample.textContent = "";
    if (!kind) return;
    var button = itemButton({ kind: name }, "new", null), px = perInch(), over = (kind.over || [0, 0, 0, 0]).map(function (inches) { return inches * px + 6; });
    button.style.margin = [over[1], over[2], over[3], over[0]].map(function (one) { return one + "px"; }).join(" ");
    button.onpointerdown = function (event) { lift(event, button, function (at) { if (at) addItem(name, at); }, null, true); };
    button.onkeydown = function (event) {
      if (event.key === "Enter" || event.key === " ") { event.preventDefault(); addItem(name, [ALL / 2, ALL / 2]); }
    };
    sample.appendChild(button);
  }

  // Let go on the map, it is asked its name. Nothing is made until Save.
  function addItem(name, at) {
    var n = 1;
    function taken() { return state.items.some(function (item) { return item.name.toLowerCase() === (KINDS[name].short + " " + n).toLowerCase(); }); }
    while (taken()) n++;
    openItem({ kind: name, name: KINDS[name].short + " " + n, at: at, turn: 0, len: KINDS[name].len, wid: KINDS[name].wid });
  }

  function editItem(item) { openItem(JSON.parse(JSON.stringify(item))); }

  function openItem(item) {
    setMode("item");
    piece = item;
    var kind = KINDS[item.kind], heads = kind.road ? 0 : (kind.heads || []).length;
    item.len = item.len || kind.len;
    item.wid = item.wid || kind.wid;
    $("itemkind").textContent = (item.id ? "" : "New: ") + kind.name;
    $("itemname").value = item.name;
    $("len").value = item.len;
    $("wid").value = item.wid;
    $("sizenote").textContent = kind.note || (kind.guess && item.len === kind.len && item.wid === kind.wid ? "(an estimate: measure yours)" : "");
    $("itemdelete").hidden = !item.id;
    $("following").hidden = !heads;
    $("second").hidden = heads < 2;
    $("head0").textContent = heads > 1 ? "Left head follows" : "Follows";
    var from = [["-", "Nothing, only its own switch"]].concat(
      state.tracks.map(function (one) { return ["t" + one.n, "Track: " + one.name]; }),
      state.items.filter(function (one) { return one.kind === "point"; }).map(function (one) { return ["p" + one.id, "Control Point: " + one.name]; }),
      state.dots.map(function (dot) { return [dot.id, "Sensor " + dot.mark + ". " + dot.name]; }));
    [0, 1].forEach(function (head) {
      var now = item.follows && item.follows[head];
      choices($("from" + head), from, from.some(function (one) { return one[0] === now; }) ? now : "-");
    });
    $("yellowlabel").hidden = !hasYellow(kind);
    $("yellow").disabled = !hasYellow(kind);
    $("red").disabled = !heads;
    $("redsays").textContent = kind.gate ? "Stays down for the train and" : (kind.type === "round" ? "Horizontal" : "Red") + " for the train and";
    $("yellowsays").textContent = "then 45 degrees for";
    $("red").value = item.follows ? item.red : 10;
    $("yellow").value = item.follows ? item.yellow : 10;
    timesShown();
    hint(item.id ? "Change it, then Save." : "Type its name, then Save. That also makes its virtual switch in Hubitat" + (kind.road ? ", and a button that changes the lights." : "."));
    draw();
    fit();
    $("itemname").focus();
    $("itemname").select();
  }

  // The seconds after a train mean something only once it follows one. A track has no after.
  function timesShown() { $("times").hidden = $("from0").value === "-" && ($("second").hidden || $("from1").value === "-"); }

  function putItem(item, at) {
    if (!at) {
      if (item.id) removeItem(item);
      else setMode("");
      return;
    }
    item.at = at;
    draw();
    // One on the form is saved with the rest of it.
    if (item !== piece) ask("/item", "POST", "&id=" + item.id + "&at=" + at.join(",")).catch(trouble);
  }

  function removeItem(item) {
    if (!window.confirm("Delete " + item.name + "? Its virtual switch in Hubitat and its dashboard tile are deleted too.")) return;
    ask("/item", "POST", "&id=" + item.id + "&off=1").then(function () { if (piece && piece.id === item.id) setMode(""); })
      .catch(function (error) { news("Not deleted: " + (error.message || "no answer from the hub")); });
  }

'''
}

private String mapHtmlRest() {
  return '''  // --- Drawing the map

  function fit() {
    var room = $("room");
    if (!picture.naturalWidth) return;
    var around = 2 * MARGIN * picture.naturalWidth;
    var scale = Math.min(room.clientWidth / (picture.naturalWidth + around), room.clientHeight / (picture.naturalHeight + around));
    var w = picture.naturalWidth * scale, h = picture.naturalHeight * scale;
    stage.style.width = w + "px";
    stage.style.height = h + "px";
    stage.style.left = (room.clientWidth - w) / 2 + "px";
    stage.style.top = (room.clientHeight - h) / 2 + "px";
    $("edge").style.inset = -MARGIN * w + "px";
    draw();
  }

  function two(number) { return (number < 10 ? "0" : "") + number; }

  function clock(ms) {
    var seconds = Math.max(0, Math.ceil(ms / 1000));
    var hours = Math.floor(seconds / 3600), minutes = Math.floor(seconds / 60) % 60;
    return (hours ? hours + ":" + two(minutes) : minutes) + ":" + two(seconds % 60);
  }

  function points(path) {
    return path.split(" ").map(function (pair) { return pair.split(",").map(Number); });
  }

  function place(element, x, y) {
    element.style.left = x / ALL * 100 + "%";
    element.style.top = y / ALL * 100 + "%";
  }

  // Halfway along the path as it looks on the screen, for its name.
  function middle(list) {
    var w = stage.clientWidth, h = stage.clientHeight, total = 0, i, run;
    function step(i) { return Math.hypot((list[i][0] - list[i - 1][0]) * w, (list[i][1] - list[i - 1][1]) * h); }
    for (i = 1; i < list.length; i++) total += step(i);
    run = total / 2;
    for (i = 1; i < list.length; i++) {
      var s = step(i);
      if (s > 0 && run <= s) return [list[i - 1][0] + (list[i][0] - list[i - 1][0]) * run / s,
                                     list[i - 1][1] + (list[i][1] - list[i - 1][1]) * run / s];
      run -= s;
    }
    return list[0];
  }

  // The label's colour, what it says, and the colour the track itself is lit in, if any. It stays white until it has
  // something to say: green while on, amber while waiting to go on.
  function look(section) {
    if (section.track == null) return ["#5b6472", ""];
    var time = section.left != null && section.to ? " " + clock(section.left - (Date.now() - received)) + " to " + section.to : "";
    if (!state.master) return ["#5b6472", "Master is off"];
    if (section.phase === "running") return ["#1d7a3a", "On" + time, "#22c55e"];
    if (section.phase === "delay" || section.phase === "resting") return ["#9a6700", "Off" + time, "#f5a80b"];
    return ["TRACK_BLUE", "Off"];
  }

  // --- Lighting the track
  // A stretch is lit by colouring the panel's own track, not by a line laid over it, which wobbled beside it (the owner,
  // 2026-12-30: "I also want the colored track to overlay the existing track"). The way saved for it is only rough, so it
  // is first moved to the middle of the track, and the colour then goes no further than the white does.
  var panel = null, painted = "", centres = {};

  function centred(path) {
    if (centres[path]) return centres[path];
    var W = panel.W, H = panel.H, deep = panel.deep, list = [], i, k, pass;
    var rough = points(path).map(function (q) { return [q[0] / ALL * W, q[1] / ALL * H]; });
    rough.forEach(function (q, n) {
      if (!n) { list.push(q); return; }
      var from = rough[n - 1], steps = Math.max(1, Math.round(Math.hypot(q[0] - from[0], q[1] - from[1]) / 3));
      for (k = 1; k <= steps; k++) list.push([from[0] + (q[0] - from[0]) * k / steps, from[1] + (q[1] - from[1]) * k / steps]);
    });
    function depth(x, y) {
      x = Math.max(0, Math.min(W - 1.01, x - 0.5));
      y = Math.max(0, Math.min(H - 1.01, y - 0.5));
      var a = Math.floor(x), b = Math.floor(y), at = b * W + a, u = x - a, v = y - b;
      return (deep[at] * (1 - u) + deep[at + 1] * u) * (1 - v) + (deep[at + W] * (1 - u) + deep[at + W + 1] * u) * v;
    }
    // The average of each with its neighbours, as many on one side as the other.
    function smooth(values, reach) {
      return values.map(function (value, n) {
        var span = Math.min(reach, n, values.length - 1 - n), sum = 0;
        for (var m = n - span; m <= n + span; m++) sum += values[m];
        return sum / (2 * span + 1);
      });
    }
    // Where two tracks meet, the white is wider than one and its middle is neither's. Those places are left out, and the
    // curve carried over them from the track on either side.
    var wide = [];
    for (pass = 0; pass < 3; pass++) {
      var sides = list.map(function (q, n) {
        var a = list[Math.max(0, n - 3)], b = list[Math.min(list.length - 1, n + 3)], l = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1;
        return [-(b[1] - a[1]) / l, (b[0] - a[0]) / l];
      });
      var most = [], offs = list.map(function (q, n) {
        var best = 0, score = -1;
        most[n] = 0;
        for (var t = -7; t <= 7; t += 0.5) {
          var here = depth(q[0] + sides[n][0] * t, q[1] + sides[n][1] * t);
          if (here > most[n]) most[n] = here;
          if (here - 0.15 * Math.abs(t) > score) { score = here - 0.15 * Math.abs(t); best = t; }
        }
        return best;
      });
      if (!pass) {
        var usual = most.slice().sort(function (a, b) { return a - b; })[Math.floor(most.length / 2)];
        most.forEach(function (d, n) { if (d > usual + 1.2) for (k = n - 4; k <= n + 4; k++) wide[k] = true; });
      }
      offs = smooth(offs.map(function (off, n) { return wide[n] ? 0 : off; }), 1);
      list = list.map(function (q, n) { return wide[n] ? q : [q[0] + sides[n][0] * offs[n], q[1] + sides[n][1] * offs[n]]; });
    }
    for (var start = 0; start < list.length;) {
      var end = start;
      while (end < list.length && !!wide[end] === !!wide[start]) end++;
      if (!wide[start]) even(start, end, 3);
      else if (start < 5 || end > list.length - 5 || !carry(start - 1, end)) even(start, end, 8);
      start = end;
    }
    function even(from, to, reach) {
      var part = list.slice(from, to), xs = smooth(part.map(function (q) { return q[0]; }), reach), ys = smooth(part.map(function (q) { return q[1]; }), reach);
      xs.forEach(function (x, n) { list[from + n] = [x, ys[n]]; });
    }
    // From one point to another, leaving and arriving the way the track lies there; not if that strays from the rough way.
    function carry(from, to) {
      var a = list[from], b = list[to], long = Math.hypot(b[0] - a[0], b[1] - a[1]), curve = [];
      function way(p, q) { var l = Math.hypot(q[0] - p[0], q[1] - p[1]) || 1; return [(q[0] - p[0]) / l * long, (q[1] - p[1]) / l * long]; }
      var out = way(list[from - 4], a), into = way(b, list[to + 4]);
      for (var n = from + 1; n < to; n++) {
        var t = (n - from) / (to - from), t2 = t * t, t3 = t2 * t;
        var at = [0, 1].map(function (c) {
          return (2 * t3 - 3 * t2 + 1) * a[c] + (t3 - 2 * t2 + t) * out[c] + (3 * t2 - 2 * t3) * b[c] + (t3 - t2) * into[c];
        });
        if (Math.hypot(at[0] - list[n][0], at[1] - list[n][1]) > 12) return false;
        curve.push(at);
      }
      curve.forEach(function (at, n) { list[from + 1 + n] = at; });
      return true;
    }
    return centres[path] = list;
  }

  // Each is a path and its colour.
  function light(stretches) {
    var key = JSON.stringify(stretches), board = $("board"), context = board.getContext("2d");
    if (key === painted) return;
    painted = key;
    context.globalCompositeOperation = "source-over";
    context.clearRect(0, 0, board.width, board.height);
    if (panel) {
      context.drawImage(panel.white, 0, 0);
      context.globalCompositeOperation = "source-atop";
    }
    context.lineWidth = board.width * 0.0136;
    context.lineJoin = "round";
    stretches.forEach(function (stretch) {
      context.strokeStyle = stretch[1];
      context.beginPath();
      (panel ? centred(stretch[0]) : points(stretch[0]).map(function (q) { return [q[0] / ALL * board.width, q[1] / ALL * board.height]; }))
        .forEach(function (q) { context.lineTo(q[0], q[1]); });
      context.stroke();
    });
  }

  // A lamp and its number's colour: green while lit, then orange going out to dark.
  function dotColour(dot) {
    if (dot.on) return ["#4ade80", "#000"];
    var part = dot.age == null ? 1 : Math.min(1, Math.max(0, dot.age) / FADE);
    return ["rgb(" + [[255, 32], [146, 38], [46, 48]].map(function (c) { return Math.round(c[0] + (c[1] - c[0]) * part); }).join(",") + ")",
            part < 0.4 ? "#000" : "#fff"];
  }

  function draw() {
    if (dragging) return;
    // Redrawing takes the focus with it, so a dot being moved by the arrow keys is given it back.
    var focus = document.activeElement && document.activeElement.dataset ? document.activeElement.dataset.key : null;
    var w = stage.clientWidth, lit = [], size = Math.max(24, w * 0.032);
    document.body.className = (own ? "own " : "") + (mode === "name" ? "naming" : mode === "move" ? "moving" : "");
    drawBoxes();
    drawSample();
    marks.textContent = "";
    drawItems();
    drawItemNames();

    state.sections.forEach(function (section) {
      if (editing && editing.id === section.id) return;
      var how = look(section), at = section.label || middle(points(section.path));
      if (how[2]) lit.push([section.path, how[2]]);
      if (hidden("labels")) return;
      var label = document.createElement(own ? "button" : "div");
      label.className = "label";
      label.dataset.key = "section" + section.id;
      label.textContent = section.name + (how[1] ? ": " + how[1] : "");
      label.style.background = how[0];
      label.style.fontSize = Math.max(15, Math.min(26, w * 0.022)) + "px";
      if (own) {
        label.type = "button";
        label.title = "Drag to move " + section.name + (mode ? "" : ", or click to change or remove it");
        // A name can be dragged at any time (2026-12-30), so a press that never moved is what opens it. The click itself is
        // only listened to from the keyboard, as lift has redrawn the label by the time a mouse's comes.
        label.onclick = function (event) { if (!mode && !event.detail) edit(section); };
        label.onpointerdown = function (event) {
          lift(event, label, function (at) { putLabel(section, at); }, function () { if (!mode) edit(section); }, true);
        };
        label.onkeydown = function (event) {
          if (mode === "move" && event.key === "Delete") putLabel(section, null);
          else nudge(event, at, function (to) { putLabel(section, to); });
        };
      }
      place(label, at[0], at[1]);
      marks.appendChild(label);
    });
    if (route) lit.push([route, "#e060f0"]);
    light(lit);
    ends.forEach(function (end, n) {
      var mark = document.createElement("div");
      mark.className = "end" + (n ? "" : " first");
      place(mark, end[0], end[1]);
      marks.appendChild(mark);
    });

    var last = null;
    state.dots.forEach(function (dot) {
      dot.age = dot.on ? 0 : (dot.ago == null ? null : dot.ago + Date.now() - received);
      if (dot.age != null && (!last || dot.age < last.age)) last = dot;
    });
    tray.textContent = "";
    if (mode === "move" && state.sensors) {
      var heading = document.createElement("b");
      heading.textContent = !state.dots.length ? "Sensors: none yet. Add them in the app under Sensors, then come back." :
        state.dots.every(function (dot) { return dot.at; }) ? "Sensors: all are on the map." : "Sensors: drag each to its place.";
      tray.appendChild(heading);
    }
    state.dots.forEach(function (dot) {
      var button = document.createElement("button");
      button.type = "button";
      button.className = "dot" + (dot.on ? " on" : "") + (dot === last ? " last" : "");
      button.dataset.key = "dot" + dot.id;
      button.textContent = dot.mark;
      button.title = dot.name;
      button.setAttribute("aria-label", "Sensor " + dot.mark + ", " + dot.name + (dot.on ? ", train here" : ""));
      var lamp = dotColour(dot);
      button.style.background = lamp[0];
      button.style.color = lamp[1];
      button.style.width = button.style.height = size + "px";
      button.style.fontSize = size * (dot.mark.length > 2 ? 0.42 : 0.58) + "px";
      button.onpointerdown = function (event) { lift(event, button, function (at) { put(dot, at); }); };
      button.onkeydown = function (event) { nudge(event, dot.at, function (at) { put(dot, at); }); };
      button.onclick = function () { if (!mode) news(dot.mark + ". " + dot.name + ", " + lately(dot)); };
      if (dot.at) {
        place(button, dot.at[0], dot.at[1]);
        marks.appendChild(button);
      } else if (mode === "move") {
        var item = document.createElement("span");
        item.appendChild(button);
        item.appendChild(document.createTextNode(dot.name));
        tray.appendChild(item);
      }
    });
    if (focus) {
      var again = document.querySelector("[data-key='" + focus + "']");
      if (again) again.focus({ preventScroll: true });
    }
    if (Date.now() > newsUntil) {
      $("news").textContent = failed || !state.sensors && " " || (!state.master ? "Master is off, so the sensors are not watched" :
                                         last ? "Last sensor: " + last.name + ", " + lately(last) : "No train has passed a sensor yet");
    }
  }

  function lately(dot) {
    if (dot.on) return "train here now";
    if (dot.age == null) return "not triggered yet";
    var s = Math.round(dot.age / 1000);
    if (s < 60) return s + (s === 1 ? " second ago" : " seconds ago");
    if (s < 3600) return Math.round(s / 60) + " min ago";
    return "over an hour ago";
  }

  function news(text) {
    $("news").textContent = text;
    newsUntil = Date.now() + 6000;
  }

  // --- Talking to the app

  function ask(path, method, more) {
    asked = Date.now();
    if (method === "POST") changes++;
    var mine = changes;
    return fetch(location.pathname + path + location.search + (more || ""), { method: method, cache: "no-store" })
      .then(function (reply) {
        if (!reply.ok) return reply.text().then(function (why) { throw new Error(why || reply.status); });
        return reply.json();
      })
      .then(function (answer) {
        failed = "";
        // An answer asked for before a change would put the dot back where it was for a moment, and one that comes
        // in the middle of a drag would leave the drag holding a dot no longer in use.
        if (mine !== changes || dragging) return;
        state = answer;
        received = Date.now();
        draw();
      });
  }

  function trouble(error) { news("Not saved: " + (error.message || "no answer from the hub")); }

  // --- Moving the sensors

  function where(event) {
    var box = stage.getBoundingClientRect();
    return [Math.round((event.clientX - box.left) / box.width * ALL), Math.round((event.clientY - box.top) / box.height * ALL)];
  }

  // On the drawing or in the room round it, which is as wide on every side.
  function inside(at) {
    var x = MARGIN * ALL, y = Math.min(2500, x * stage.clientWidth / stage.clientHeight);
    return at[0] >= -x && at[1] >= -y && at[0] <= ALL + x && at[1] <= ALL + y;
  }

  function put(dot, at) {
    dot.at = at;
    draw();
    ask("/place", "POST", "&id=" + dot.id + (at ? "&at=" + at.join(",") : "")).catch(trouble);
  }

  // Taken off the map, a name goes back to the middle of its track: only Remove this name takes it away.
  function putLabel(section, at) {
    section.label = at;
    draw();
    ask("/label", "POST", "&id=" + section.id + (at ? "&at=" + at.join(",") : "")).catch(trouble);
  }

  // done is given the place it was let go, or null if that is off the map; click is for a press that never moved.
  // always is for what may be moved without the button for placing things.
  function lift(event, button, done, click, always) {
    if (mode !== "move" && !always || dragging || event.button > 0) return;
    event.preventDefault();
    button.focus();
    dragging = button;
    var moved = false, x = event.clientX, y = event.clientY;
    // A copy follows the finger: a touch ends if the button it began on is taken out of the tray.
    var ghost = button.cloneNode(true);
    ghost.style.margin = 0;
    ghost.style.position = "absolute";
    if (!ghost.style.transform) ghost.style.transform = "translate(-50%, -50%)";
    function follow(e) {
      if (!moved && Math.hypot(e.clientX - x, e.clientY - y) < 4) return;
      if (!moved) { marks.appendChild(ghost); document.body.classList.add("lifting"); button.style.opacity = 0.3; }
      moved = true;
      var at = where(e);
      place(ghost, at[0], at[1]);
    }
    function drop(e) {
      window.removeEventListener("pointermove", follow);
      window.removeEventListener("pointerup", drop);
      window.removeEventListener("pointercancel", drop);
      dragging = null;
      button.style.opacity = "";
      draw();
      if (e.type === "pointercancel") return;
      var at = where(e);
      if (moved) done(inside(at) ? at : null);
      else if (click) click();
    }
    window.addEventListener("pointermove", follow);
    window.addEventListener("pointerup", drop);
    window.addEventListener("pointercancel", drop);
  }

  function nudge(event, from, done, always) {
    var by = { ArrowLeft: [-50, 0], ArrowRight: [50, 0], ArrowUp: [0, -50], ArrowDown: [0, 50] }[event.key];
    if (mode !== "move" && !always || !by) return;
    event.preventDefault();
    var at = from ? [from[0] + by[0], from[1] + by[1]] : [ALL / 2, ALL / 2];
    if (inside(at)) done(at);
  }

  // --- Finding the way along the track
  // The drawing is read into a grid. Track is whatever is not white, with the small white circles at the joints filled
  // in. The way is then found as a train would go: in short steps, each turning only a little, so that it runs straight
  // over a crossing and never turns back on itself at a switch.

  // Its cells, W across and at most tallest down, with every gap up to twice close filled. deep is how far each cell is
  // inside the track, plus close.
  function readTrack(W, tallest, close) {
    var H = Math.max(1, Math.round(W * picture.naturalHeight / picture.naturalWidth)), i, x, y;
    if (H > tallest) { W = Math.round(W * tallest / H); H = tallest; }
    var canvas = document.createElement("canvas");
    canvas.width = W;
    canvas.height = H;
    var context = canvas.getContext("2d");
    context.fillStyle = "#fff";
    context.fillRect(0, 0, W, H);
    context.imageSmoothingQuality = "high";
    context.drawImage(picture, 0, 0, W, H);
    var data = context.getImageData(0, 0, W, H).data, track = new Uint8Array(W * H);
    for (i = 0; i < W * H; i++) track[i] = (data[i * 4] + data[i * 4 + 1] + data[i * 4 + 2]) / 3 < 225 ? 1 : 0;
    // How far each cell is from the nearest of a kind, by two sweeps.
    function distance(kind) {
      var d = new Float32Array(W * H);
      for (i = 0; i < W * H; i++) d[i] = track[i] === kind ? 0 : 1e6;
      function near(at, x, y, by) { if (x >= 0 && y >= 0 && x < W && y < H) d[at] = Math.min(d[at], d[y * W + x] + by); }
      for (y = 0; y < H; y++) for (x = 0; x < W; x++) {
        i = y * W + x; near(i, x - 1, y, 1); near(i, x, y - 1, 1); near(i, x - 1, y - 1, 1.4); near(i, x + 1, y - 1, 1.4);
      }
      for (y = H - 1; y >= 0; y--) for (x = W - 1; x >= 0; x--) {
        i = y * W + x; near(i, x + 1, y, 1); near(i, x, y + 1, 1); near(i, x + 1, y + 1, 1.4); near(i, x - 1, y + 1, 1.4);
      }
      return d;
    }
    // Out and back again: a circle or a hairline gap is filled, the space between two tracks is not.
    var out = distance(1);
    for (i = 0; i < W * H; i++) track[i] = out[i] <= close ? 1 : 0;
    return { W: W, H: H, track: track, deep: distance(0), distance: distance };
  }

  function readGrid() {
    var CLOSE = 3, read = readTrack(540, 900, CLOSE), track = read.track, count = read.W * read.H, i;
    for (i = 0; i < count; i++) track[i] = read.deep[i] > CLOSE ? 1 : 0;
    var number = new Int32Array(count).fill(-1), cells = [];
    for (i = 0; i < count; i++) if (track[i]) { number[i] = cells.length; cells.push(i); }
    return { W: read.W, H: read.H, number: number, cells: cells, middle: read.distance(0) };
  }

  // The panel: the drawing's track as plain white lines, taken in from each side so that tracks side by side stay apart
  // and the drawing's stray hairlines go.
  function drawBoard() {
    var CLOSE = 5, IN = 4, board = $("board");
    centres = {};
    painted = "none";
    try {
      var read = readTrack(1400, 1800, CLOSE), canvas = document.createElement("canvas");
      canvas.width = board.width = read.W;
      canvas.height = board.height = read.H;
      var context = canvas.getContext("2d"), white = context.createImageData(read.W, read.H);
      for (var i = 0; i < read.deep.length; i++) {
        white.data[i * 4] = white.data[i * 4 + 1] = white.data[i * 4 + 2] = 255;
        white.data[i * 4 + 3] = 255 * Math.max(0, Math.min(1, read.deep[i] - CLOSE - IN + 0.5));
      }
      context.putImageData(white, 0, 0);
      panel = { W: read.W, H: read.H, deep: read.deep, white: canvas };
      picture.className = "";
    } catch (e) {
      panel = null;
      board.width = 1400;
      board.height = Math.round(1400 * picture.naturalHeight / picture.naturalWidth);
      picture.className = "plain";
    }
  }

  // The middle of the track nearest to a click, or null if there is none near. The nearest cell of track first, and then
  // the middle of that track only, so that a click never lands on the one beside it.
  function snap(at) {
    var g = grid, cx = at[0] / ALL * g.W, cy = at[1] / ALL * g.H;
    function search(x0, y0, reach, cost) {
      var best = null, least = 1e9;
      for (var y = Math.max(0, Math.floor(y0 - reach)); y < Math.min(g.H, y0 + reach + 1); y++) {
        for (var x = Math.max(0, Math.floor(x0 - reach)); x < Math.min(g.W, x0 + reach + 1); x++) {
          var i = y * g.W + x, away = Math.hypot(x - x0, y - y0);
          if (g.number[i] < 0 || away > reach) continue;
          var price = cost(away, g.middle[i]);
          if (price < least) { least = price; best = [x, y]; }
        }
      }
      return best;
    }
    var on = search(cx, cy, 14, function (away) { return away; });
    return on && search(on[0], on[1], 4, function (away, deep) { return away * 0.3 - deep; });
  }

  // From one point to the next (2026-12-30: "I need to allow multiple points when selecting a track"; it was three clicks and
  // one search before, which took the wrong track between them). heading is the way the last piece was going, which this
  // one has to carry on, so that it cannot turn back; the first may set off either way. Gives the cells passed and the
  // heading at the end.
  function findWay(from, to, heading) {
    var g = grid, WAYS = 32, STEP = 5, count = g.cells.length, h, k;
    var before = new Int32Array(count * WAYS).fill(-2), cost = new Int32Array(count * WAYS).fill(2147483647);
    var done = new Uint8Array(count * WAYS), queue = [];
    function add(at, value, parent) {
      if (value >= cost[at]) return;
      cost[at] = value;
      before[at] = parent;
      (queue[value] = queue[value] || []).push(at);
    }
    var first = g.number[from[1] * g.W + from[0]];
    for (h = 0; h < WAYS; h++) {
      var off = heading == null ? 0 : Math.min((h - heading + WAYS) % WAYS, (heading - h + WAYS) % WAYS);
      if (off <= 3) add(first * WAYS + h, off * 4, -1);
    }
    for (var value = 0; value < queue.length; value++) {
      if (!queue[value]) continue;
      for (k = 0; k < queue[value].length; k++) {
        var at = queue[value][k];
        if (done[at]) continue;
        done[at] = 1;
        var cell = g.cells[Math.floor(at / WAYS)], x = cell % g.W, y = Math.floor(cell / g.W);
        h = at % WAYS;
        if (value && Math.hypot(x - to[0], y - to[1]) <= 4) {
          var way = [];
          for (var s = at; s >= 0; s = before[s]) {
            cell = g.cells[Math.floor(s / WAYS)];
            way.push([cell % g.W, Math.floor(cell / g.W)]);
          }
          way.reverse()[way.length - 1] = to;
          return { cells: way, heading: h };
        }
        for (var turn = -1; turn <= 1; turn++) {
          var next = (h + turn + WAYS) % WAYS, angle = next * 2 * Math.PI / WAYS;
          var nx = Math.round(x + STEP * Math.cos(angle)), ny = Math.round(y + STEP * Math.sin(angle));
          if (nx < 0 || ny < 0 || nx >= g.W || ny >= g.H) continue;
          var n = g.number[ny * g.W + nx], half = g.number[((y + ny) >> 1) * g.W + ((x + nx) >> 1)];
          if (n < 0 || half < 0) continue;
          var price = 50 + (turn ? 2 : 0) + Math.round(25 * Math.max(0, 3.5 - g.middle[ny * g.W + nx]));
          add(n * WAYS + next, value + price, at);
        }
      }
      queue[value] = null;
    }
    return null;
  }

  // Only the points needed to keep within a fraction of a cell of the way found: a few dozen, not hundreds.
  function thin(list, slack) {
    if (list.length < 3) return list;
    var a = list[0], b = list[list.length - 1], far = 0, at = 0, length = Math.hypot(b[0] - a[0], b[1] - a[1]);
    for (var i = 1; i < list.length - 1; i++) {
      var p = list[i], off = length < 0.01 ? Math.hypot(p[0] - a[0], p[1] - a[1]) :
        Math.abs((b[0] - a[0]) * (a[1] - p[1]) - (a[0] - p[0]) * (b[1] - a[1])) / length;
      if (off > far) { far = off; at = i; }
    }
    if (far <= slack) return [a, b];
    return thin(list.slice(0, at + 1), slack).slice(0, -1).concat(thin(list.slice(at), slack));
  }

  function toMap(p) { return [Math.round((p[0] + 0.5) / grid.W * ALL), Math.round((p[1] + 0.5) / grid.H * ALL)]; }

  // --- Naming a stretch of track

  // Only the buttons for what is being done are there (2026-12-30: "hide the track button and do the opposite").
  function setMode(next) {
    mode = next;
    ends = [];
    ways = [];
    route = null;
    editing = null;
    piece = null;
    $("form").hidden = mode !== "name";
    $("itemform").hidden = mode !== "item";
    $("show").hidden = mode === "item" || !own && $("more").getAttribute("aria-expanded") !== "true";
    tray.hidden = mode !== "move";
    $("move").textContent = "Place sensors";
    $("move").hidden = mode !== "" || !state.sensors;
    $("nameit").hidden = $("adding").hidden = $("sample").hidden = mode !== "";
    $("done").hidden = mode !== "move";
    if (mode === "name") pick(null);
    else hint(mode === "move" ? "Drag things to their places, anywhere inside the dashed line, or outside it to take them away. A name taken outside goes back to its track." :
              resting());
    draw();
    fit();
  }

  function resting() {
    return $("kind").value ? "Drag the picture beside the list onto the map, then name it." :
      "Choose something to add from the list. Drag anything on the map to move it, or click it to change it.";
  }

  function hint(text) { $("hint").textContent = text; }

  function choices(list, all, value) {
    list.textContent = "";
    all.forEach(function (one) {
      var option = document.createElement("option");
      option.value = one[0];
      option.textContent = one[1];
      list.appendChild(option);
    });
    list.value = value;
  }

  // A named track to change, or null for a new one.
  function pick(section) {
    editing = section;
    ends = [];
    ways = [];
    route = section ? section.path : null;
    choices($("which"), [["", "Add a New Track"]].concat(state.sections.map(function (one) { return [one.id, one.name]; })), section ? section.id : "");
    choices($("track"), [["", "Nothing, it stays white"]].concat(state.tracks.map(function (one) { return [one.n, one.name]; })),
            section && section.track != null ? section.track : "");
    $("title").value = section ? section.name : "";
    $("remove").hidden = !section;
    hint(section ? "Change its name and Save. If it is on the wrong track, click its start on the map to mark it again." :
                   "Click where the track starts.");
    pointed();
  }

  function edit(section) {
    setMode("name");
    pick(section);
    $("title").focus();
  }

  function closed() { return ends.length > 2 && ends[ends.length - 1].cell === ends[0].cell; }

  // The way through all the points so far.
  function pointed() {
    $("undo").disabled = !ends.length;
    $("cancel").textContent = editing || ends.length ? "Cancel" : "Done naming";
    if (ends.length) {
      var way = [ends[0].cell];
      ways.forEach(function (piece) { way = way.concat(piece.cells.slice(1)); });
      var slack = 0.6, few = thin(way, slack);
      while (few.length > 150) few = thin(way, slack *= 1.5);
      route = ways.length ? few.map(function (p) { return toMap(p).join(","); }).join(" ") : null;
    }
    draw();
  }

  stage.addEventListener("click", function (event) {
    if (mode !== "name") return;
    try {
      if (!grid) grid = readGrid();
    } catch (e) {
      hint("The drawing could not be read by this browser.");
      return;
    }
    if (closed()) { hint("The loop is closed. Type its name and Save, or Undo last point."); return; }
    var cell = snap(where(event)), last = ends[ends.length - 1];
    if (!cell) { hint("There is no track there. Click on the track itself."); return; }
    if (last && Math.hypot(cell[0] - last.cell[0], cell[1] - last.cell[1]) < 6) { hint("That is the point you just made. Click farther along the track."); return; }
    if (last) {
      // Near the start is the start, which closes a loop.
      if (ends.length > 1 && Math.hypot(cell[0] - ends[0].cell[0], cell[1] - ends[0].cell[1]) < 9) cell = ends[0].cell;
      var piece = findWay(last.cell, cell, ways.length ? ways[ways.length - 1].heading : null);
      if (!piece) { hint("The track does not run on from your last point to there. Click a nearer point, or Undo last point."); return; }
      ways.push(piece);
    }
    var end = toMap(cell);
    end.cell = cell;
    ends.push(end);
    pointed();
    hint(ends.length === 1 ? "Now click points along the track, in order. At a turnout, click just past it on the side you want." :
         closed() ? "The loop is closed. Type its name and Save." :
         "Keep clicking along the track to its end, or back to the start for a loop. Then type its name and Save. If the color goes the wrong way, Undo last point and click a nearer one.");
  });

  $("which").onchange = function () {
    var id = this.value;
    pick(state.sections.filter(function (one) { return String(one.id) === id; })[0] || null);
  };
  $("undo").onclick = function () {
    ends.pop();
    ways.pop();
    if (!ends.length) route = editing ? editing.path : null;
    pointed();
    hint(ends.length ? "Click the next point along the track." : "Click where the track starts.");
  };
  $("done").onclick = function () { setMode(""); };
  window.addEventListener("keydown", function (event) { if (event.key === "Escape" && mode && !dragging) setMode(""); });
  $("cancel").onclick = function () { setMode(""); };
  $("remove").onclick = function () {
    if (!editing || !window.confirm("Remove the name " + editing.name + "? The track itself stays on the map.")) return;
    ask("/forget", "POST", "&id=" + editing.id).then(function () { setMode(""); }).catch(trouble);
  };
  $("form").onsubmit = function (event) {
    event.preventDefault();
    var name = $("title").value.trim();
    if (!editing && !route || ends.length === 1) { hint("Click at least two points along the track first."); return; }
    if (!name) { hint("Give it a name first."); $("title").focus(); return; }
    var more = "&name=" + encodeURIComponent(name) + "&track=" + $("track").value +
               (editing ? "&id=" + editing.id : "") + (ends.length ? "&path=" + encodeURIComponent(route) : "");
    ask("/name", "POST", more).then(function () {
      // A change is one thing done, but new tracks come several at a time.
      if (editing) { setMode(""); return; }
      pick(null);
      hint(name + " is saved. Click where the next track starts, or Done naming.");
    }).catch(trouble);
  };
  $("itemcancel").onclick = function () { setMode(""); };
  $("itemdelete").onclick = function () { removeItem(piece); };
  $("turnleft").onclick = function () { piece.turn = (piece.turn + 345) % 360; draw(); };
  $("turnright").onclick = function () { piece.turn = (piece.turn + 15) % 360; draw(); };
  $("itemname").oninput = function () { piece.name = this.value; draw(); };
  $("len").oninput = $("wid").oninput = function () { if (+this.value > 0) { piece[this.id] = Math.round(+this.value * 10000) / 10000; draw(); } };
  $("from0").onchange = $("from1").onchange = function () { timesShown(); fit(); };
  $("kind").onchange = function () { draw(); hint(resting()); fit(); };
  $("itemform").onsubmit = function (event) {
    event.preventDefault();
    var item = piece, kind = KINDS[item.kind], heads = kind.road ? 0 : (kind.heads || []).length, name = $("itemname").value.trim(), save = this.querySelector(".main");
    if (!name) { hint("Give it a name first."); return; }
    var more = (item.id ? "&id=" + item.id : "&kind=" + item.kind) + "&name=" + encodeURIComponent(name) + "&at=" + item.at.join(",") +
      "&turn=" + item.turn + "&len=" + item.len + "&wid=" + item.wid;
    if (heads) more += "&follows=" + [$("from0").value].concat(heads > 1 ? [$("from1").value] : []).join(",") + "&red=" + ($("red").value || 10) +
      "&yellow=" + (hasYellow(kind) ? $("yellow").value || 0 : 0);
    // Save pressed twice must not make two.
    save.disabled = true;
    ask("/item", "POST", more).then(function () {
      setMode("");
      news(name + " is saved.");
      // One added while its kind is hidden would seem to vanish, so its box is ticked again.
      if (hidden(item.kind)) show(item.kind, true);
    }).catch(function (error) { hint("Not saved: " + (error.message || "no answer from the hub")); })
      .then(function () { save.disabled = false; });
  };
  $("move").onclick = function () { setMode("move"); };
  $("nameit").onclick = function () { setMode("name"); };

  // --- Starting up

  // The dashboard's tile around this page, covered from edge to edge as the app's other tiles are.
  function fillTile() {
    try {
      var frame = window.frameElement, tile = frame && frame.closest(".tile");
      if (!tile) return;
      tile.style.setProperty("position", "relative", "important");
      tile.style.setProperty("padding", "0", "important");
      tile.style.setProperty("overflow", "hidden", "important");
      Array.prototype.forEach.call(tile.querySelectorAll(".tile-contents, .tile-primary"), function (box) {
        box.style.setProperty("position", "static", "important");
      });
      var title = tile.querySelector(".tile-title");
      if (title) title.style.setProperty("visibility", "hidden", "important");
    } catch (e) {}
  }

  picture.onload = function () { grid = null; drawBoard(); fit(); };
  picture.onerror = function () { stage.hidden = true; $("missing").hidden = false; $("bar").hidden = true; };
  window.addEventListener("resize", fit);
  $("bar").hidden = !own;
  $("more").hidden = own;
  $("more").onclick = function () {
    this.setAttribute("aria-expanded", this.getAttribute("aria-expanded") !== "true");
    setMode("");
  };
  choices($("kind"), [["", "Choose an accessory or signal"]].concat(Object.keys(KINDS).map(function (name) { return [name, KINDS[name].name]; })), "");
  fillTile();
  setMode("");
  picture.src = "/local/MAP_PICTURE";

  // Every 2 seconds: a train is over a sensor for a moment only, but the hub keeps when, so none is missed.
  setInterval(function () {
    fillTile();
    if (document.hidden || dragging) return;
    if (Date.now() - asked > 1900) ask("/state", "GET").catch(function () { failed = "No answer from the hub"; });
    draw();
  }, 1000);
</script>
</body>
</html>'''
}

// --- Putting the tracks on dashboards ------------------------------------------------------------------------

// Hubitat has no supported way for an app to change a dashboard. This asks the hub for the same pages its own dashboard
// editor uses, as worked out by two open projects, kingpanther13/Hubitat-local-MCP-server and
// imdrewsf/Dashboard-Layout-Studio (2026-12-14). A hub update could change them, so every step checks what it reads, only
// ever adds, apart from taking off the tiles of this app's own deleted devices, and gives up rather than guess. Nothing about running the trains depends on it.

def updateDashboards() {
  // Two Dones close together must not both create the new dashboard.
  if (now() - ((atomicState.dashboardsBusy ?: 0) as Long) < 120000) {
    runIn(30, "updateDashboards")
    return
  }
  atomicState.dashboardsBusy = now()
  List results = []
  // A tile asked for from a Shelly's page goes back even if it was deleted. One still there is not added twice.
  List asked = (atomicState.shellysAsked ?: []) as List
  atomicState.shellysAsked = []
  try {
    asked.each { forgetTiles(it.toString()) }
    List ids = chosenDashboards()
    if (ids.contains(newDashboard())) {
      ids = ids - newDashboard()
      String name = settings.newDashboardName?.trim()
      try {
        String id = createDashboard(name)
        if (!ids.contains(id)) ids = ids + id
        // Ticked in place of "Add a new dashboard", so that the next Done does not make another.
        app.updateSetting("dashboards", [value: ids, type: "enum"])
        app.removeSetting("newDashboardName")
      } catch (Exception e) {
        log.error "Could not create the dashboard ${name}: ${e.message}"
        results << "Could not create ${name}: ${e.message}".toString()
      }
    }
    Map added = atomicState.dashboardTiles ?: [:]
    String mapId = updateMapDashboard(added, results)
    // Forget what was put on a dashboard that is no longer ticked, so ticking it again puts it all back.
    added = added.findAll { id, tiles -> ids.contains(id.toString()) || id.toString() == mapId }
    ids.each { id ->
      try {
        added[id] = addToDashboard(id, (added[id] ?: []) as List, results)
      } catch (Exception e) {
        log.error "Could not update dashboard ${id}: ${e.message}"
        results << "Could not update dashboard ${id}: ${e.message}".toString()
      }
    }
    atomicState.dashboardTiles = added
  } finally {
    atomicState.dashboardResults = results
    atomicState.dashboardsBusy = 0
    asked.each { id -> tellShelly(id.toString(), "Status tile: " + results.join(" ").replace("already up to date", "already on it")) }
  }
}

// A deleted device's tiles would stay on its dashboards, showing nothing. These are this app's own devices only, so
// taking their tiles off cannot touch anything else on a dashboard (2026-12-15, the owner's request; until then this
// code only ever added). Left until the button's work is over, like updateDashboards, and runs once for many removals.
private void queueTileRemoval(List ids) {
  if (!ids) return
  atomicState.tilesToRemove = ((atomicState.tilesToRemove ?: []) + ids).collect { it.toString() }.unique()
  runIn(5, "removeTiles")
}

def removeTiles() {
  if (now() - ((atomicState.dashboardsBusy ?: 0) as Long) < 120000) {
    runIn(30, "removeTiles")
    return
  }
  List ids = (atomicState.tilesToRemove ?: []).collect { it.toString() }
  if (!ids) return
  atomicState.dashboardsBusy = now()
  List results = []
  try {
    // Every dashboard on the hub, not only those ticked here: the owner may have put a tile on any of them by hand.
    Map dashboards = dashboardsOnHub()
    if (dashboards == null) {
      results << "Could not read the hub's dashboards, so no tiles were taken off. Remove them by hand."
    } else {
      dashboards.each { id, name ->
        try {
          removeFromDashboard(id.toString(), ids, results)
        } catch (Exception e) {
          log.warn "Dashboard ${name}: could not take tiles off: ${e.message}"
          results << "${name}: could not be checked for tiles to take off (${e.message}).".toString()
        }
      }
    }
    // Their names go too, so the list of what was put on each dashboard does not grow for ever.
    atomicState.dashboardTiles = (atomicState.dashboardTiles ?: [:]).collectEntries { id, tiles ->
      [(id): (tiles as List).findAll { tile -> !ids.contains(tile.toString().tokenize(":")[0]) }]
    }
    atomicState.tilesToRemove = []
  } finally {
    atomicState.dashboardResults = results
    atomicState.dashboardsBusy = 0
  }
}

private Map tileTypes() {
  return ["tracks": "Tracks", "accessories": "Accessories", "sensors": "Sensors", "shellys": "Shellys", "map": "Layout map accessories"]
}

private List chosenTileTypes() {
  return [settings.deleteTileTypes ?: []].flatten().collect { it.toString() }.findAll { tileTypes().containsKey(it) }
}

// Delete Tiles (2027-01-01). Only from the dashboards ticked here. The names stay on each dashboard's list of what was
// put on it, so the next Save does not put them back; Add Tiles to the Dashboard does.
def deleteTiles() {
  if (now() - ((atomicState.dashboardsBusy ?: 0) as Long) < 120000) {
    runIn(30, "deleteTiles")
    return
  }
  List types = (atomicState.tileTypesToDelete ?: []) as List
  if (!types) return
  atomicState.dashboardsBusy = now()
  List results = []
  try {
    List going = wantedTiles().findAll { it.group in types }
    List names = going.collect { tileName(it) }
    // Every tile of the app's own devices, whatever template it has been given since. Of a real device, only the tile the
    // app would add: any other is the owner's.
    List ours = going.collect { it.device }.unique().findAll { virtualDeviceNames().keySet().contains(it) }
    Map added = (atomicState.dashboardTiles ?: [:]) as Map
    (chosenDashboards() - newDashboard()).each { id ->
      try {
        Map dashboard = readDashboard(id)
        Map layout = readLayout(id, dashboard.token as String)
        List kept = (layout.tiles as List).findAll { tile ->
          !ours.contains(tile.device?.toString()) &&
            !names.contains(tileName([device: tile.device?.toString(), template: tile.template, templateExtra: tile.templateExtra]))
        }
        int gone = layout.tiles.size() - kept.size()
        if (gone > 0) {
          backUpLayout(id, layout)
          saveLayout(id, dashboard.token as String, withWrappedNames(layout + [tiles: kept], virtualDeviceNames()))
        }
        added[id] = (((added[id] ?: []) as List) + names).unique()
        log.info "Dashboard ${dashboard.name}: deleted ${gone} tiles (${types.collect { tileTypes()[it] }.join(', ')})"
        results << "${dashboard.name}: deleted ${gone} tiles.".toString()
      } catch (Exception e) {
        log.error "Could not delete tiles from dashboard ${id}: ${e.message}"
        results << "Could not delete tiles from dashboard ${id}: ${e.message}".toString()
      }
    }
    atomicState.dashboardTiles = added
    atomicState.tileTypesToDelete = []
  } finally {
    atomicState.dashboardResults = results
    atomicState.dashboardsBusy = 0
  }
}

// Only tiles for the given devices go; every other tile, and the rest of the layout, is written back as it was read.
private void removeFromDashboard(String id, List ids, List results) {
  Map dashboard = readDashboard(id)
  Map layout = readLayout(id, dashboard.token as String)
  List kept = (layout.tiles as List).findAll { !ids.contains(it.device?.toString()) }
  int gone = layout.tiles.size() - kept.size()
  if (gone == 0) return
  Map changed = withWrappedNames(layout + [tiles: kept], virtualDeviceNames())
  backUpLayout(id, layout)
  saveLayout(id, dashboard.token as String, changed)
  log.info "Dashboard ${dashboard.name}: took off ${gone} tiles"
  results << "${dashboard.name}: took off ${gone} tiles.".toString()
}

// The dashboards keep a list of the tiles ever put on them, so one the owner deletes is not put back. This takes a
// virtual device off that list, for when what it stands for has changed and the next update should add it again.
private void forgetTiles(String deviceId) {
  Map added = atomicState.dashboardTiles ?: [:]
  if (!added) return
  atomicState.dashboardTiles = added.collectEntries { id, tiles ->
    [(id): (tiles as List).findAll { !it.toString().startsWith(deviceId + ":") }]
  }
  debug "the tiles of device ${deviceId} will be added to the dashboards again"
}

private String newDashboard() {
  return "new"
}

private List chosenDashboards() {
  return [settings.dashboards ?: []].flatten().collect { it.toString() }
}

// The tiles wanted, each with the virtual device it is for. Every track has its countdown tile, and one with a level has
// a dimmer tile as well to set it by.
private List wantedTiles() {
  List wanted = []
  // The master's countdown page (2026-12-21), or the hub's Switch tile for a master the driver could not be used for.
  if (masterSwitch()) {
    boolean ours = masterSwitch().hasAttribute("tile")
    wanted << [device: masterSwitch().id.toString(), template: ours ? "attribute" : "switches", templateExtra: ours ? "tile" : null,
               group: "master"]
  }
  trackList().findAll { trackSwitch(it) }.each { n ->
    String id = trackSwitch(n).id.toString()
    String group = isAccessory(n) ? "accessories" : "tracks"
    wanted << [device: id, template: "attribute", templateExtra: "tile", group: group]
    if (hasLevels(n)) wanted << [device: id, template: "dimmer", group: group]
    // The real device's own slider as well, for a Motor Controller track (2026-12-20, 2.2.69: "add tiles for the Motor
    // Control devices too", the ZEN56 driver's channel devices). Moving it works the device directly: off or 0 stops the
    // track, on starts its run, and a new level lasts until the app next sets one.
    // One that can hold the app's page has that instead, two tiles high, with its current (2026-12-28, 2.3.2).
    if (controlType(n) == "Motor Controller") {
      List paged = tiledDevices(n).collect { it.id.toString() }
      devices(n).findAll { hasLevel(it) }.each { device ->
        String did = device.id.toString()
        wanted << (paged.contains(did) ? [device: did, template: "attribute", templateExtra: "tile", tall: true, group: group]
                                       : [device: did, template: "dimmer", group: group])
      }
    }
  }
  // Only a sensor's first virtual device goes on a dashboard (2026-12-15), as its light: an Attribute tile of "tile".
  sensorList().findAll { sensorDevice(it, 1) }.each { c ->
    wanted << [device: sensorDevice(c, 1).id.toString(), template: "attribute", templateExtra: "tile", group: "sensors"]
  }
  // Each Shelly with an output in the app's lists (2027-01-01).
  shellys().keySet().each { id ->
    wanted << [device: id, template: "attribute", templateExtra: "tile", tall: true, group: "shellys"]
  }
  // Everything added to the layout map, as the hub's own on and off tile (2027-01-01).
  // The traffic signals' button has the hub's Button tile, whose templateExtra is the button's number.
  mapItems().each { item ->
    if (mapItemDevice(item)) wanted << [device: mapItemDevice(item).id.toString(), template: "switches", group: "map"]
    if (mapButton(item)) wanted << [device: mapButton(item).id.toString(), template: "buttons", templateExtra: "1", group: "map"]
  }
  // One colour device on several channels' tracks is still one tile.
  return wanted.unique { tileName(it) }
}

private String tileName(Map tile) {
  return tile.device + ":" + tile.template + ":" + (tile.templateExtra ?: "")
}

private String tileKind(Map tile) {
  return tile.device + ":" + (tile.template == "attribute" && tile.templateExtra == "tile" ? "page" : "control")
}

// Adds what is missing and returns the names of all the tiles ever added there. One the owner has since deleted is on
// that list, and so is not put back.
private List addToDashboard(String id, List addedBefore, List results, List wanted = wantedTiles()) {
  Map dashboard = readDashboard(id)
  Map layout = readLayout(id, dashboard.token as String)
  noteOffColour(layout)
  List tiles = layout.tiles as List

  // A dashboard showing devices it says it was not given has been misread. Writing the list back would take them away.
  List selected = dashboard.devices as List
  if (!selected && tiles.any { it.device?.toString()?.isInteger() }) {
    throw new IllegalStateException("its device list could not be read, so it was left alone")
  }

  List missing = wanted.collect { it.device }.unique().findAll { !selected.contains(it) }
  if (missing) {
    List all = selected + missing
    postForm(id, ["settings[devicesPicked]": all.join(","), "devicesPicked.type": "capability.*",
                  "devicesPicked.multiple": "true"])
    List after = readDashboard(id).devices as List
    List lost = all.findAll { !after.contains(it) }
    if (lost) throw new IllegalStateException("the hub did not keep devices ${lost.join(', ')} on it, check its settings")
  }

  // A tile counts as there whatever template the owner has since given it (2026-12-18: Put back tiles added a second
  // master tile, its first given another template). The app's own page is one kind, any control another.
  List present = tiles.collect { tileKind([device: it.device?.toString(), template: it.template,
                                           templateExtra: it.template == "attribute" ? it.templateExtra : ""]) }
  List fresh = wanted.findAll { !present.contains(tileKind(it)) && !addedBefore.contains(tileName(it)) }
  Map changed = fresh ? withTiles(layout, fresh) : layout
  changed = withWrappedNames(changed, virtualDeviceNames())
  if (fresh || changed.customCSS != layout.customCSS) {
    backUpLayout(id, layout)
    saveLayout(id, dashboard.token as String, changed)
  }
  log.info "Dashboard ${dashboard.name}: added ${missing.size()} devices and ${fresh.size()} tiles"
  results << (fresh || missing ? "${dashboard.name}: added ${fresh.size()} tiles." :
                                 "${dashboard.name}: already up to date.").toString()
  return (addedBefore + wanted.collect { tileName(it) }).unique()
}

// A copy of the layout with the tiles in rows above everything already there, which moves down to make room (2027-01-01,
// the owner's request; below it until then): the master and the tracks, the accessories from a new row, then the sensors
// from another. The layout map goes below.
private Map withTiles(Map layout, List fresh) {
  List tiles = (layout.tiles as List).collect { it }
  int columns = wholeNumber(layout.cols, 4)
  int gap = wholeNumber(layout.gridGap, 5)
  int wide = cellsFor(layout.colWidth, gap)
  int high = cellsFor(layout.rowHeight, gap)
  // The owner may have made the app's tiles smaller by hand (2026-12-18: "The new tiles do not have ... their shorter
  // height"). New ones are then made the size of the last of the app's tiles already there.
  List ours = virtualDeviceNames().keySet().collect { it.toString() }
  Map model = (layout.tiles as List).findAll { ours.contains(it.device?.toString()) }.max { wholeNumber(it.id, 0) }
  if (model) {
    wide = Math.max(1, wholeNumber(model.colSpan, wide))
    high = Math.max(1, wholeNumber(model.rowSpan, high))
  }
  if (wide > columns) wide = columns
  int perRow = columns.intdiv(wide)
  // Alone on a dashboard, the layout map has all of it (2026-12-29). Cells with no set size share out the screen, so
  // the ones there are will do; cells of a set size are counted out to about 1200 by 900 pixels.
  if (!tiles && fresh.size() == 1 && fresh[0].map) {
    int across = wholeNumber(layout.colWidth, 0)
    int down = wholeNumber(layout.rowHeight, 0)
    int allColumns = across > 0 ? Math.max(1, 1200.intdiv(across + gap)) : columns
    int allRows = down > 0 ? Math.max(1, 900.intdiv(down + gap)) : Math.max(1, wholeNumber(layout.rows, 1))
    return layout + [tiles: [bareTile(fresh[0]) + [id: 0, row: 1, col: 1, rowSpan: allRows, colSpan: allColumns]],
                     cols: Math.max(columns, allColumns), rows: Math.max(wholeNumber(layout.rows, 1), allRows)]
  }

  int nextId = 0
  tiles.each { tile -> nextId = Math.max(nextId, wholeNumber(tile.id, 0) + 1) }
  List placed = []
  int row = 1
  // The master's tile stays at the top (2027-01-01, the owner's request): one already there comes up first, as it is,
  // ahead of the tracks in their row, or in a row of its own if it is another size.
  String masterDevice = masterSwitch()?.id?.toString()
  List masters = fresh.any { !it.map } ? tiles.findAll { masterDevice != null && it.device?.toString() == masterDevice } : []
  Map master = masters.find { it.template == "attribute" } ?: (masters ? masters[0] : null)
  if (master) {
    tiles = tiles.findAll { !it.is(master) }
    int masterHigh = Math.max(1, wholeNumber(master.rowSpan, 1))
    if (masterHigh != high || Math.max(1, wholeNumber(master.colSpan, 1)) != wide || !fresh.any { it.group == "tracks" && !it.tall }) {
      placed << (master + [row: 1, col: 1])
      row += masterHigh
      master = null
    }
  }
  ["tracks", "accessories", "sensors", "shellys", "map"].each { group ->
    List those = fresh.findAll { !it.map && (it.group == group || (group == "tracks" && it.group == "master")) }
    if (group == "tracks" && master) those = [master] + those
    // A Motor Control device's page is twice the height (2026-12-28), in rows of its own below the rest of its group.
    [those.findAll { !it.tall }, those.findAll { it.tall }].each { part ->
      if (!part) return
      int tall = part[0].tall ? high * 2 : high
      part.eachWithIndex { tile, i ->
        boolean kept = master != null && tile.is(master)
        placed << bareTile(tile) + [id: kept ? tile.id : nextId, row: row + i.intdiv(perRow) * tall, col: 1 + (i % perRow) * wide,
                                    rowSpan: tall, colSpan: wide]
        if (!kept) nextId++
      }
      row += ((part.size() - 1).intdiv(perRow) + 1) * tall
    }
  }
  // All by the same amount, so the owner's own arrangement of them is kept.
  int down = row - 1
  if (down > 0) tiles = tiles.collect { tile -> (tile as Map) + [row: wholeNumber(tile.row, 1) + down] }
  tiles.each { tile -> row = Math.max(row, wholeNumber(tile.row, 1) + wholeNumber(tile.rowSpan, 1)) }
  // The layout map is four tiles each way, or as wide as the dashboard if that is less (2026-12-29).
  fresh.findAll { it.map }.each { tile ->
    placed << bareTile(tile) + [id: nextId, row: row, col: 1, rowSpan: high * 4, colSpan: Math.min(columns, wide * 4)]
    nextId++
    row += high * 4
  }
  tiles = tiles + placed
  int lastRow = row - 1
  return layout + [tiles: tiles, cols: columns, rows: Math.max(wholeNumber(layout.rows, 1), lastRow)]
}

// Without what only this app means by it.
private Map bareTile(Map tile) {
  return tile.findAll { k, v -> !(k in ["tall", "map", "group"]) }
}

// The master and track virtual devices as id: name.
private Map virtualDeviceNames() {
  Map names = [:]
  ([masterSwitch()] + trackList().collect { trackSwitch(it) } + sensorList().collect { sensorDevice(it, 1) } +
   mapItemDevices()).findAll { it }.each { names[it.id.toString()] = it.displayName }
  return names
}

// A tile cuts its device's name off at one line, and "Virtual Switch - Christmas - Christmas Train" is longer than that.
// The dashboard's own CSS can wrap it (2026-12-14). Simply allowing the title to wrap did not work, so this is the way
// dashboard owners do it: the title is hidden and its name drawn again, over the bottom of the tile, by a rule that can
// wrap. The name is therefore in the CSS, and a renamed device needs Done pressed here. Taps go through it to the tile.
// Ours is one marked block, for these devices' tiles and no others, and is written afresh each time. The rest of the
// owner's CSS is kept as it is.
private Map withWrappedNames(Map layout, Map names) {
  String opening = "/* Model Train Controller: wrap long names */"
  String closing = "/* Model Train Controller: end */"
  String css = layout.customCSS ?: ""
  int from = css.indexOf(opening)
  int to = css.indexOf(closing)
  if (from >= 0 && to > from) css = css.substring(0, from) + css.substring(to + closing.length())

  // A sensor's light tile draws its name itself and fills the whole tile with its colour (2026-12-16: "the device name
  // is not shown and the color doesn't fill the tile"): its title is hidden, and the boxes between the tile and the
  // tile's page are not positioned, so the page covers the tile from edge to edge.
  List sensorIds = sensorList().collect { sensorDevice(it, 1)?.id?.toString() }.findAll { it }
  List trackIds = trackList().collect { trackSwitch(it)?.id?.toString() }.findAll { it }
  // The master's countdown page is laid out as a track's is (2026-12-21).
  if (masterSwitch()?.hasAttribute("tile")) trackIds << masterSwitch().id.toString()
  List rules = layout.tiles.findAll { names[it.device?.toString()] }.collect { tile ->
    String title = "#tile-" + tile.id + " .tile-title"
    // No colour is set here any more (2026-12-18: "I only want my virtual devices, not including the master switch, to be
    // in my colors. I want the other devices in their own colors"). These rules go by the tile's number, which is
    // only right until tiles are moved or deleted, so a colour could land on someone else's tile. The track and
    // sensor tiles colour themselves from inside, by fillTile, which needs no number.
    // A track's countdown tile is its own page now, as a sensor's light is, and is laid out the same way (2026-12-17).
    if ((tile.device?.toString() in sensorIds || tile.device?.toString() in trackIds) && tile.template == "attribute") {
      String tileId = "#tile-" + tile.id
      return title + " { visibility: hidden !important; }\n" +
        tileId + " { overflow: hidden !important; }\n" +
        tileId + " .tile-contents, " + tileId + " .tile-primary { position: static !important; }"
    }
    title + " { visibility: hidden !important; overflow: visible !important; }\n" +
      title + "::after { content: " + cssText(names[tile.device.toString()] as String) + " !important; " +
      "visibility: visible !important; position: absolute !important; left: 0 !important; right: 0 !important; " +
      "bottom: 0 !important; padding: 0 4px 2px !important; text-align: center !important; " +
      "white-space: normal !important; overflow-wrap: anywhere !important; line-height: 1.2 !important; " +
      "pointer-events: none !important; }"
  }
  css = css.trim()
  if (rules) css = (css ? css + "\n\n" : "") + opening + "\n" + rules.join("\n") + "\n" + closing
  return css == (layout.customCSS ?: "").trim() ? layout : layout + [customCSS: css]
}

// The background of the tracks' tiles: the owner's choice from the page, or a medium blue (2026-12-17; lighter than the
// first, #2b6cb0).
private String trackBlue() {
  String chosen = atomicState.trackColour
  return chosen ?: "#4a90d9"
}

// An accessory's tiles are light red (2026-12-22, the owner's choice), or the colour chosen at the top of its row.
private String accessoryColour() {
  String chosen = atomicState.accessoryColour
  return chosen ?: "#f08080"
}

private String tileColour(int n) {
  return isAccessory(n) ? accessoryColour() : trackBlue()
}

// Hubitat has no colour input, so this is the browser's own picker. It cannot write a setting: it sends the colour to the
// app at once, and the tiles change with it. Only the app's own countdown and sensor tiles take it (2026-12-18).
// One for the tracks and one for the sensors (2026-12-17).
private String colourPicker(String kind) {
  String token = atomicState.accessToken
  if (!token) return "Turn on OAuth for Model Train Controller in Apps Code to choose the tiles' background colour."
  boolean sensors = kind == "sensors"
  boolean accessories = kind == "accessories"
  String url = "/apps/api/" + app.id + "/colour?access_token=" + token + "&amp;kind=" + kind
  String note = sensors ? "mtcSensorColourNote" : (accessories ? "mtcAccessoryColourNote" : "mtcColourNote")
  return "<label style='display:flex;align-items:center;gap:10px'>" +
         (sensors ? "Background for Sensor Tiles, dark green while triggered " :
                    (accessories ? "Background for Accessory Tiles " : "Background for Tracks and Devices Tiles ")) +
         "<input type='color' value='" + (sensors ? sensorColour() : (accessories ? accessoryColour() : trackBlue())) +
         "' style='width:60px;height:32px;border:none;padding:0;cursor:pointer' " +
         "onchange=\"var note = document.getElementById('" + note + "'); note.textContent = 'Saving...'; " +
         "fetch('" + url + "&amp;c=' + encodeURIComponent(this.value), {method: 'POST'}).then(function (r) { " +
         "note.textContent = r.ok ? '" + "Saved." +
         "' : 'Not saved'; })" +
         ".catch(function () { note.textContent = 'Not saved'; });\">" +
         "<span id='" + note + "' style='font-size:12px'></span></label>"
}

// The sensor tiles' background while not triggered: their own choice, or the tracks'.
private String sensorColour() {
  String chosen = atomicState.sensorColour
  return chosen ?: trackBlue()
}

def tileColourChosen() {
  String colour = params.c
  if (!(colour ==~ /#[0-9a-fA-F]{6}/)) return render(status: 400, contentType: "text/plain", data: "Not a colour")
  setTileColour(params.kind in ["sensors", "accessories"] ? params.kind as String : "tracks", colour.toLowerCase())
  return render(status: 200, contentType: "text/plain", data: "Saved")
}

private void setTileColour(String kind, String colour) {
  if (kind == "sensors") {
    atomicState.sensorColour = colour
    log.info "Sensor tiles' background colour is now ${sensorColour()}"
  } else if (kind == "accessories") {
    atomicState.accessoryColour = colour
    log.info "Accessory tiles' background colour is now ${accessoryColour()}"
  } else {
    atomicState.trackColour = colour
    log.info "Track tiles' background colour is now ${trackBlue()}"
  }
  eachTrack("show") { n -> showTrack(n) }
  sensorList().each { c -> showSensorLight(c) }
}

// A name as a quoted CSS string. The characters that could end the string, or the style sheet, go in as their codes.
private String cssText(String text) {
  return "\"" + text.replace("\\", "\\5c ").replace("\"", "\\22 ").replace("<", "\\3c ").replaceAll("\\s+", " ") + "\""
}

// How many cells make a tile big enough for the switch and the countdown. A cell with no set size is a whole tile.
// 90 pixels since the switch and the text were made smaller (2026-12-18; it was 150).
private int cellsFor(size, int gap) {
  int pixels = wholeNumber(size, 0)
  if (pixels <= 0 || pixels >= 90) return 1
  return (90 + gap + pixels + gap - 1).intdiv(pixels + gap)
}

private int wholeNumber(value, int otherwise) {
  String text = value?.toString()
  return text?.isInteger() ? text as Integer : otherwise
}

// Every red on the tiles is the red of a switch tile that is off (2026-12-16: "make all red colors the same as an off
// actual switch red background"). That is the dashboard's own colour, from its Colors settings, which the layout keeps
// in customColors as template, state and bgColor. Read whenever a dashboard is: the first with one is used, and the
// tiles show their old red until then.
private void noteOffColour(Map layout) {
  def entry = (layout?.customColors ?: []).find { it instanceof Map && it.state?.toString() == "off" &&
                                                 it.template?.toString()?.startsWith("switch") && it.bgColor }
  // Only what a CSS colour is made of: the value goes into the tiles' pages.
  String colour = entry?.bgColor?.toString()?.trim()
  if (colour && colour ==~ /[#A-Za-z0-9(),.% ]+/ && atomicState.offRed != colour) {
    atomicState.offRed = colour
    eachTrack("recolour") { n -> showTrack(n) }
  }
}

private String offRed() {
  return atomicState.offRed ?: "#d32f2f"
}

// Every original Hubitat Dashboard on the hub as id: name, or null if they could not be read.
private Map dashboardsOnHub() {
  try {
    Map parent = dashboardParent()
    Map found = [:]
    (parent?.children ?: []).each { child ->
      if (appType(child) == "Dashboard") {
        found[(child.data?.id ?: child.id).toString()] = (child.data?.name ?: "Dashboard").toString()
      }
    }
    return found
  } catch (Exception e) {
    log.warn "Could not read the hub's dashboards: ${e.message}"
    return null
  }
}

// The built-in app the dashboards belong to. Its name has a registered trade mark sign in the middle.
private Map dashboardParent() {
  Map answer = parseJson(getPage("/hub2/appsList").text as String)
  if (!(answer?.apps instanceof List)) throw new IllegalStateException("the hub's list of apps was not as expected")
  return answer.apps.find { appType(it).startsWith("Hubitat") && appType(it).endsWith("Dashboard") }
}

private String appType(Map node) {
  return (node.data?.type ?: node.type ?: "").toString()
}

private String createDashboard(String name) {
  if (!name) throw new IllegalStateException("it needs a name")
  Map before = dashboardsOnHub()
  if (before == null) throw new IllegalStateException("the hub's dashboards could not be read")
  // Made by an earlier try that failed later on, or simply asked for twice.
  String same = before.find { id, label -> label == name }?.key
  if (same) return same

  Map parent = dashboardParent()
  if (!parent) throw new IllegalStateException("add the built-in app Hubitat Dashboard under Apps first")
  Map answer = getPage("/installedapp/createchild/hubitat/Dashboard/parent/" + (parent.data?.id ?: parent.id), null, false)
  List numbers = (answer.location ?: "").toString().findAll(/\d+/)
  String id = answer.location?.contains("/installedapp/configure/") && numbers ? numbers.last() : null
  if (!id) {
    // Some hub versions follow the redirect themselves. The new one is then whichever was not there before.
    List extra = (dashboardsOnHub() ?: [:]).keySet().findAll { !before.containsKey(it) } as List
    if (extra.size() != 1) throw new IllegalStateException("the hub did not say which dashboard it made, look in Apps")
    id = extra[0]
  }
  // It exists now, so a name that does not take is no reason to fail: the next Done would only make a second one.
  try {
    postForm(id, ["label": name, "label.type": "text", "label.multiple": "false"])
  } catch (Exception e) {
    log.warn "The new dashboard ${id} could not be named ${name}, name it under Apps: ${e.message}"
  }
  log.info "Created the dashboard ${name}"
  return id
}

// A dashboard's name, its access token and the devices it has been given.
private Map readDashboard(String id) {
  Map status = parseJson(getPage("/installedapp/statusJson/" + id).text as String)
  if (status?.installedApp?.name != "Dashboard") throw new IllegalStateException("it is no longer on the hub")
  if (!(status.appSettings instanceof List)) throw new IllegalStateException("its settings could not be read")
  String token = status.appState?.find { it.name == "accessToken" }?.value
  if (!token) throw new IllegalStateException("it has no access token, open it once and try again")

  // The hub leaves the setting out altogether when no device has been chosen.
  List devices = []
  Map picked = status.appSettings.find { it.name == "devicesPicked" }
  if (picked) {
    if (picked.deviceIdsForDeviceList == null) throw new IllegalStateException("its device list could not be read")
    devices = picked.deviceIdsForDeviceList.toString().findAll(/\d+/)
  }
  return [name: status.installedApp.label ?: "Dashboard " + id, token: token, devices: devices]
}

private Map readLayout(String id, String token) {
  Map layout = parseJson(getPage(layoutPath(id), layoutQuery(id, token)).text as String)
  if (!(layout?.tiles instanceof List)) throw new IllegalStateException("its layout could not be read")
  return layout
}

private void saveLayout(String id, String token, Map layout) {
  Map saved = null
  httpPost([uri: "http://127.0.0.1:8080", path: layoutPath(id), query: layoutQuery(id, token), textParser: true,
            timeout: 30, requestContentType: "application/json", body: groovy.json.JsonOutput.toJson(layout)]) { response ->
    saved = parseJson(pageText(response))
  }
  if (!(saved?.tiles instanceof List) || saved.tiles.size() != layout.tiles.size()) {
    throw new IllegalStateException("the hub did not confirm the change to its tiles, open it and look")
  }
}

// Only the first, which is how the dashboard was before this app touched it. To go back, paste the file into the
// dashboard's own Settings, Advanced, Layout.
private void backUpLayout(String id, Map layout) {
  List done = atomicState.dashboardBackups ?: []
  if (done.contains(id) || !layout.tiles) return
  String file = "modelTrainController-dashboard-" + id + ".json"
  uploadHubFile(file, groovy.json.JsonOutput.toJson(layout).getBytes("UTF-8"))
  atomicState.dashboardBackups = done + id
  log.info "Saved a copy of dashboard ${id} as ${file} in File Manager"
}

private String layoutPath(String id) {
  return "/apps/api/" + id + "/dashboard/" + id + "/layout"
}

// The layout wants a token that is new with every load of the dashboard's page, as well as the dashboard's own.
private Map layoutQuery(String id, String token) {
  String html = getPage("/apps/api/" + id + "/dashboard/" + id, [access_token: token]).text ?: ""
  def match = html =~ /javascriptRequestToken\s*=\s*["']([^"']+)["']/
  if (!match.find()) {
    throw new IllegalStateException("its page could not be opened. It may have a PIN, or LAN access turned off")
  }
  return [access_token: token, requestToken: match.group(1)]
}

// Sets fields of a dashboard's settings page, and leaves those not mentioned as they are.
private void postForm(String id, Map fields) {
  Map form = [formAction: "update", id: id, version: "1", appTypeId: "", appTypeName: "", currentPage: "mainPage",
              pageBreadcrumbs: "[]", referrer: "", url: "", _cancellable: "false"]
  httpPost([uri: "http://127.0.0.1:8080", path: "/installedapp/update/json", textParser: true, timeout: 30,
            requestContentType: "application/x-www-form-urlencoded", body: form + fields]) { response ->
    if (response.status >= 400) throw new IllegalStateException("the hub refused the change")
  }
}

// The hub talking to itself, which needs no login even when its pages do. Returns the text, and the address it was sent
// on to if it was.
private Map getPage(String path, Map query = null, boolean follow = true) {
  Map request = [uri: "http://127.0.0.1:8080", path: path, textParser: true, timeout: 20]
  if (query) request.query = query
  if (!follow) request.followRedirects = false
  Map answer = [:]
  try {
    httpGet(request) { response ->
      answer = [text: pageText(response), location: response.headers?."Location"?.toString()]
    }
  } catch (Exception e) {
    // With following turned off, being sent on is reported as an error. It is the answer that was wanted.
    String location = null
    if (!follow) {
      try {
        location = e.response?.headers?."Location"?.toString()
      } catch (Exception ignored) {
        location = null
      }
    }
    if (!location) throw e
    answer = [text: "", location: location]
  }
  return answer
}

private String pageText(response) {
  def data = response.data
  if (data == null) return ""
  return data instanceof String ? data : data.text
}

private Map parseJson(String text) {
  def parsed = text ? new groovy.json.JsonSlurper().parseText(text) : null
  return parsed instanceof Map ? parsed : null
}

// --- Phases and their timing ----------------------------------------------------------------------------------

private String phase(int n) {
  return saved(n, "phase") ?: "off"
}

private void setPhase(int n, String name) {
  // The start goes first: read between the two writes, a new phase with an old start would look overdue.
  save(n, "phaseStarted", now())
  // Stopped by a sensor, a track stays stopped until it next starts, which only the master or its virtual device can do
  // (2026-12-16). An off, a schedule's end for one, leaves it stopped.
  if (name != "off") save(n, "stoppedBy", null)
  save(n, "phase", name)
  // A sensor's times last for the one run it started.
  if (name == "off" || name == "resting") {
    save(n, "sensorDelay", null)
    save(n, "sensorRun", null)
    save(n, "beforeSensor", null)
    save(n, "sensorFrom", null)
    save(n, "sensorFromDevice", null)
  }
}

// A contact only reports when it changes, so a train stopped over the sensor sends nothing more once its cycle is done
// (2026-12-15). At the end of the run, a sensor 1 still closed, or a relay still on, counts as its next trigger and
// does what the sensor's "State After its Cycle" says. Otherwise the track goes back to its own cycle, and the sensor is
// marked done, so that its next trigger does the same. Each run still has its own off, and the master's off ends it all.
private void sensorRunEnds(int n) {
  def from = saved(n, "sensorFrom")
  Integer c = from == null ? null : from as Integer
  boolean ours = c != null && sensorList().contains(c) && controlledTrack(c) == n
  // A run Sensor Device 2 started simply ends: the track goes back to where it was.
  if (ours && saved(n, "sensorFromDevice") == 2) {
    endSensorCycle(n)
    return
  }
  def real = ours ? realSensor(c, 1) : null
  // Hold leaves the track on and waits for Device 2 (2026-12-18: "it is still turning off the relay after the delay & run
  // cycles"): a crossing gate stays down until the end of the train has passed.
  if (ours && afterCycleChoice(c) == "hold") {
    atomicState[sKey(c, "done")] = null
    if (holding(c)) {
      // Held already, so this is the longest run allowed: the off that does not depend on Device 2.
      atomicState[sKey(c, "holding")] = null
      stopTrack(n, "held for the longest time a track may stay on")
    } else {
      startHold(c, n)
    }
    return
  }
  // Stop the Cycle stops it here (2026-12-16: "I set Sensor 1 to Stop. The device still cycled and restarted"): the
  // track does not go back to its own cycle, and a train still over the sensor holds it until it opens.
  if (ours && afterCycleChoice(c) == "stop") {
    boolean still = real && isClosed(real)
    stopTrack(n, sSetting(c, "name1") + "'s run is over, stopping the cycle")
    atomicState[sKey(c, "done")] = null
    atomicState[sKey(c, "held")] = still ? true : null
    markStopped(n, c)
    return
  }
  if (ours && real && isClosed(real) && masterIsOn()) {
    afterCycle(c, n, sSetting(c, "name1") + " is still triggered")
    return
  }
  endSensorCycle(n)
  if (ours) atomicState[sKey(c, "done")] = true
}

// The owner's choice per sensor (2026-12-16): once its delay and run are over, its next trigger starts a new cycle,
// lets the track carry on with its own cycle, or stops the track. Used once; the trigger after that is a normal one.
private String afterCycleChoice(int c) {
  return sSetting(c, "afterCycle") ?: "new"
}

// Shown on the track's tile and the sensor's as "Stopped by" and the sensor's name. Until the master is turned off or on,
// or the track's virtual device or its real device is turned on, nothing else starts it (2026-12-16: "it should not
// restart regardless of successive triggers"): no sensor and no schedule.
private void markStopped(int n, int c) {
  save(n, "stoppedBy", c)
  showTrack(n)
}

private boolean stoppedBySensor(int n) {
  return phase(n) == "off" && saved(n, "stoppedBy") != null
}

// The name of the sensor that stopped it, for the tiles (2026-12-16: "Can it say stopped by sensor X?").
private String stoppedByName(int n) {
  return stoppedBySensor(n) ? sensorTitle(saved(n, "stoppedBy") as Integer) : null
}

private Map afterCycleChoices() {
  return ["new": "Start a New Cycle", "continue": "Continue the Last Cycle", "stop": "Stop the Cycle", "hold": "Hold"]
}

private void afterCycle(int c, int n, String reason) {
  atomicState[sKey(c, "done")] = null
  switch (afterCycleChoice(c)) {
    case "continue":
      if (sensorRun(n) != null || saved(n, "sensorDelay") != null) {
        endSensorCycle(n)
      } else if (phase(n) != "off") {
        log.info "${trackName(n)}: ${reason}, it carries on with its own cycle"
      } else if (trackSwitch(n) && allowedNow(n)) {
        beginTrack(n, reason + ", back to its own cycle")
      } else {
        log.info "${trackName(n)}: ${reason}, but it is outside its schedule"
      }
      break
    case "stop":
      // A train still over the sensor must not start it again (2026-12-16): sensor 1 is held until it opens.
      atomicState[sKey(c, "held")] = true
      if (phase(n) != "off") stopTrack(n, reason + ", stopping the cycle")
      else log.info "${trackName(n)}: ${reason}, it is already off"
      markStopped(n, c)
      break
    default:
      if (saved(n, "beforeSensor") == null) {
        save(n, "beforeSensor", [phase: phase(n), started: saved(n, "phaseStarted")])
      }
      startSensorCycle(c, n, reason)
  }
}

// When a sensor's run is over the track goes back to where it was before the sensor took it over (2026-12-15: "reset to
// its original settings when it is no longer powered by the sensor cycle"). One that was resting or waiting out its
// Start Delay carries on with it, timed from when it began, as if the sensor had never come; one that was off goes off.
private void endSensorCycle(int n) {
  Map before = saved(n, "beforeSensor") as Map
  String was = before?.phase
  if (!(was in ["resting", "delay"]) || stateOff(n) || !masterIsOn() || !allowedNow(n) || (was == "resting" && restSeconds(n) == 0)) {
    stopTrack(n, "the sensor's run time is over")
    return
  }
  setPhase(n, was)
  save(n, "phaseStarted", before.started as Long)
  save(n, "sensorDelay", null)
  save(n, "sensorRun", null)
  save(n, "beforeSensor", null)
  save(n, "sensorFrom", null)
  save(n, "sensorFromDevice", null)
  log.info "${trackName(n)}: the sensor's run time is over, back to its own cycle"
  // Its own wait may have run out while the sensor had it: then it goes straight on, with no off in between.
  if (now() >= phaseEnds(n)) {
    endPhase(n)
  } else {
    armPhaseTimer(n)
    turnOff(n)
    showTrack(n)
  }
}

// Set while a sensor's delay or run is under way: its own times stand in for the track's (2026-12-15).
private Long sensorRun(int n) {
  return saved(n, "sensorRun") as Long
}

// A perpetual track runs until the master goes off, unless this run is a sensor's.
private boolean endless(int n) {
  return perpetual(n) && sensorRun(n) == null
}

private void endPhase(int n) {
  // A timer left over from an earlier phase must not cut this one short.
  if (now() < phaseEnds(n) - 1000) return

  switch (phase(n)) {
    case "delay":
      if (stateOff(n) && saved(n, "sensorDelay") == null) stopTrack(n, "its State is Off")
      else startRun(n, "start delay is over")
      break
    case "resting":
      if (stateOff(n)) stopTrack(n, "its State is Off")
      else if (allowedNow(n)) startRun(n, "delay time is over")
      else stopTrack(n, "outside its schedule")
      break
    case "running":
      if (sensorRun(n) != null) sensorRunEnds(n)
      else if (runIsCapped(n)) stopTrack(n, "reached the longest time a track may stay on")
      else if (restSeconds(n) > 0 && allowedNow(n)) rest(n, "run time is over")
      else stopTrack(n, "run time is over")
      break
  }
}

// Worked out from the start and the settings, never stored, so a changed setting cannot leave a stale end behind.
private long phaseEnds(int n) {
  long started = (saved(n, "phaseStarted") ?: 0) as Long
  if (phase(n) == "running" && endless(n)) return farFuture()
  long seconds = 0
  switch (phase(n)) {
    case "delay":
      seconds = saved(n, "sensorDelay") != null ? saved(n, "sensorDelay") as Long : startDelaySeconds(n)
      break
    case "running":
      if (sensorRun(n) != null) seconds = Math.min(sensorRun(n), maxRunSeconds())
      else seconds = runIsCapped(n) ? maxRunSeconds() : runSeconds(n)
      break
    case "resting":
      seconds = restSeconds(n)
      break
  }
  return started + seconds * 1000
}

// All the tracks share one handler, so overwrite has to be false or each would cancel the others' timers. The ones
// left over from a track's earlier phases are harmless: endPhase checks the clock first.
private void armPhaseTimer(int n) {
  // Nothing to time: a perpetual run ends with the master, which the minute check also watches.
  if (phase(n) == "running" && endless(n)) return
  long seconds = (phaseEnds(n) - now() + 999).intdiv(1000)
  if (seconds < 1) seconds = 1
  runIn(seconds, "phaseEnded", [overwrite: false, data: [track: n]])
  debug "${trackName(n)}: ${phase(n)} for ${seconds} more seconds"
}

// With its State Off a track has no cycle: no run time, so a run by hand is held only to the longest allowed, and no
// rest or Start Delay (2026-12-18: "never cycle the track per the delay and run times").
private long runSeconds(int n) {
  return stateOff(n) ? 0 : minutesAndSeconds(n, "run", 0)
}

private long restSeconds(int n) {
  return perpetual(n) || stateOff(n) ? 0 : minutesAndSeconds(n, "rest", 0)
}

private long startDelaySeconds(int n) {
  return perpetual(n) || stateOff(n) ? 0 : minutesAndSeconds(n, "startDelay", unsetStartDelay(n))
}

// A time's minutes and its seconds box together (2026-12-18). Seconds are held to the page's 0 to 59.
private long minutesAndSeconds(int n, String name, long unsetMinutes) {
  long m = Math.max(0L, minutes(n, name + "Minutes", unsetMinutes))
  def seconds = setting(n, name + "Seconds")
  long sec = Math.max(0L, Math.min(59L, seconds == null ? 0L : seconds as Long))
  return m * 60 + sec
}

// A Start Delay never entered is 0. It was 5 for a track set to Delay, until every track was set to On (2026-12-15).
private long unsetStartDelay(int n) {
  return 0
}

// The default has to match the one shown on the page: a number the owner left as it was may never have been saved.
private long minutes(int n, String name, long unset) {
  def value = setting(n, name)
  return value == null ? unset : value as Long
}

// Hours and, since 2026-12-21, minutes. Hours left empty are the 12 they always were; at least a minute in all.
private long maxRunSeconds() {
  long hours = settings.maxHours == null ? 12 : settings.maxHours as Long
  long minutes = settings.maxMinutes == null ? 0 : settings.maxMinutes as Long
  long seconds = hours * 3600 + minutes * 60
  return seconds < 60 ? 60 : seconds
}

// Continuous still has an end. Only a perpetual track is ever turned on without an off to follow it.
private boolean runIsCapped(int n) {
  return runSeconds(n) == 0 || runSeconds(n) > maxRunSeconds()
}

// --- The master's times ---------------------------------------------------------------------------------------

// The master's start or end time on the day that many days from today, or null if it has none.
private Long momentOn(String name, int day) {
  String time = settings[name]
  if (!settings.masterTimes || !time) return null
  Calendar calendar = Calendar.getInstance(location.timeZone)
  calendar.setTime(timeToday(time, location.timeZone))
  calendar.add(Calendar.DAY_OF_MONTH, day)
  return calendar.getTimeInMillis()
}

private Long nextMoment(String name) {
  return [0, 1].collect { momentOn(name, it) }.find { it != null && it > now() }
}

private Long lastMoment(String name) {
  return [0, -1].collect { momentOn(name, it) }.find { it != null && it <= now() }
}

// Stands for "no end" where a time is needed. Ten years, as the largest number there is would overflow when added to.
private long farFuture() {
  return now() + 315360000000L
}

// --- Schedule -------------------------------------------------------------------------------------------------

// Asked afresh every minute rather than set as a cron at save time, so sunset moves with the season and a window
// that opened while the hub was restarting is still noticed.
private void checkWindow(int n) {
  boolean wasOpen = saved(n, "windowOpen") == true
  if (!hasSchedule(n)) {
    if (wasOpen) save(n, "windowOpen", false)
    return
  }
  boolean isOpen = currentWindow(n) != null
  if (isOpen && !wasOpen) {
    save(n, "windowOpen", true)
    armWindowEnd(n)
    // A track already started by hand keeps going; the window's end will stop it.
    if (phase(n) == "off" && !stoppedBySensor(n) && !heldBySensor(n)) beginTrack(n, "schedule began")
  } else if (wasOpen && !isOpen) {
    save(n, "windowOpen", false)
    stopTrack(n, "schedule ended")
  }
}

private void armWindowEnd(int n) {
  Map window = currentWindow(n)
  if (window) runOnce(new Date(window.end as Long), "windowEnded", [overwrite: false, data: [track: n]])
}

private boolean allowedNow(int n) {
  return !hasSchedule(n) || currentWindow(n) != null
}

// The window we are inside, or null. Yesterday's is looked at too, for one that runs past midnight.
private Map currentWindow(int n) {
  for (int day in [0, -1]) {
    Map window = windowOn(n, day)
    if (window && now() >= (window.begins as Long) && now() < (window.end as Long)) return window
  }
  return null
}

// The window that begins the given number of days from today, or null if there is none that day.
private Map windowOn(int n, int day) {
  if (!dayChosen(n, day)) return null
  Long begins = boundary(n, "start", day)
  Long ends = boundary(n, "end", day)
  if (begins == null || ends == null) return null
  if (ends <= begins) ends = boundary(n, "end", day + 1)
  // "5:30 pm to sunset" has nothing to run once sunset is before 5:30. Without this it would run until the next day's
  // sunset.
  long longestSunWindow = 18 * 3600 * 1000
  boolean usesSun = boundaryType(n, "start") != "time" || boundaryType(n, "end") != "time"
  if (usesSun && (ends - begins) > longestSunWindow) return null
  return [begins: begins, end: ends]
}

private Long boundary(int n, String which, int day) {
  String type = boundaryType(n, which)
  Date base = null
  int offset = 0
  if (type == "time") {
    String time = setting(n, which + "Time")
    if (time) base = timeToday(time, location.timeZone)
  } else {
    // Today's sun stands in for yesterday's and tomorrow's. They differ by a minute or two, and the window is worked
    // out again every minute, so by the time it matters the day is the right one.
    base = getSunriseAndSunset()[type]
    offset = (setting(n, which + "Offset") ?: 0) as Integer
  }
  if (!base) {
    debug "${trackName(n)}: no ${which} time for the schedule"
    return null
  }
  Calendar calendar = Calendar.getInstance(location.timeZone)
  calendar.setTime(base)
  calendar.add(Calendar.DAY_OF_MONTH, day)
  calendar.add(Calendar.MINUTE, offset)
  return calendar.getTimeInMillis()
}

private String boundaryType(int n, String which) {
  return setting(n, which + "Type") ?: "time"
}

// A window belongs to the day it begins on: Friday 8 pm to 1 am is Friday's.
private boolean dayChosen(int n, int day) {
  List chosen = [setting(n, "days") ?: []].flatten()
  if (!chosen) return true
  Calendar calendar = Calendar.getInstance(location.timeZone)
  calendar.add(Calendar.DAY_OF_MONTH, day)
  return chosen.contains(dayNames()[calendar.get(Calendar.DAY_OF_WEEK) - 1])
}

private List dayNames() {
  return ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]
}

// --- One track's settings, saved values and devices ----------------------------------------------------------

// A plain String, not a GString: the two hash differently, and a map would not find one by the other.
private String key(int n, String name) {
  return "t" + n + "_" + name
}

private setting(int n, String name) {
  return settings[key(n, name)]
}

private saved(int n, String name) {
  return atomicState[key(n, name)]
}

private void save(int n, String name, value) {
  atomicState[key(n, name)] = value
}

private String trackName(int n) {
  return setting(n, "name") ?: (isAccessory(n) ? "Accessory " : "Track ") + n
}

// State, On unless the owner chose Off (2026-12-18: "A device needs to start with an off or on state"). Off, the track
// never starts itself; only a sensor or a hand turns it on. A new setting, not the Start Status of 2026-12-15, so
// nothing left over from that one counts. A perpetual track has no State.
private boolean stateOff(int n) {
  return !perpetual(n) && setting(n, "state") == "Off"
}

// For effects rather than trains: on at once with the master, and off with it (2026-12-14). It has no run time, delays or
// schedule, and the owner chose for it to have no longest run either.
private boolean perpetual(int n) {
  return setting(n, "perpetual") == true
}

private boolean hasSchedule(int n) {
  return !perpetual(n) && setting(n, "scheduleEnable") == true
}

// A device removed from the hub is a normal thing to find here, not an error. The app's own virtual switches are left
// out: a track that controlled a track's switch would be turning itself on and off.
private List allDevices() {
  return (listed("allDevices") + listed("allAccessoryDevices")).unique { it.id.toString() }
}

// One of the two lists at the top of their rows: the tracks' (2026-12-14) and the accessories' (2026-12-22).
private List listed(String name) {
  List own = getChildDevices().collect { it.id.toString() }
  return (settings[name] ?: []).findAll { it != null && !own.contains(it.id.toString()) }
}

// The track's setting holds ids; the devices themselves come from the list at the top of the page.
// What the track turns on and off.
private List devices(int n) {
  return allDevices().findAll { chosenIds(n).contains(it.id.toString()) }
}

private List chosenIds(int n) {
  return [setting(n, "devices") ?: []].flatten().collect { it.toString() }
}

// Asked of the command rather than the model, so the Zooz ZEN56 RGBW dimmer (2026-12-14) counts whichever driver it is
// using, and so does any other dimmer.
private boolean hasLevel(device) {
  return device.hasCommand("setLevel")
}

private List controlTypes() {
  return ["Outlet", "Switch", "Motor Controller", "Dimmer", "Relay"]
}

// Outlet (2026-12-14) and Relay (2026-12-15) were added for the names they give the virtual device. Both work as Switch
// does.
private boolean hasLevels(int n) {
  return controlType(n) in ["Motor Controller", "Dimmer"]
}

// Switch unless the owner says otherwise. A track with a dimmer from before there was a choice (2026-12-14) counts as
// Dimmer, or it would lose its level and come on at whatever it was last set to.
private String controlType(int n) {
  String chosen = setting(n, "controlType") ?: saved(n, "controlType")
  // Motor Control was renamed Motor Controller (2026-12-15). A track saved before then is read as the new name.
  if (chosen == "Motor Control") return "Motor Controller"
  // Contact Sensor was a Control Type for one day (2026-12-15), until sensors got a list of their own.
  if (chosen == "Contact Sensor") return "Switch"
  if (chosen) return chosen
  return saved(n, "label") && devices(n).any { hasLevel(it) } ? "Dimmer" : "Switch"
}

private boolean usesLevel(int n, device) {
  return hasLevels(n) && hasLevel(device)
}

// The owner's pattern, "Virtual Switch - Christmas Train". The last part was the real device's name until the owner
// asked for the track's name instead (2026-12-15).
private String virtualName(int n) {
  return "Virtual " + controlType(n) + " - " + trackName(n)
}

private String levelKey(int n, device) {
  return key(n, "level" + device.id)
}

private int levelFor(int n, device) {
  def value = saved(n, "liveLevel" + device.id)
  if (value == null) value = settings[levelKey(n, device)]
  return value == null ? 100 : withinPercent(value)
}

private int withinPercent(value) {
  int level = value as Integer
  return level < 0 ? 0 : (level > 100 ? 100 : level)
}

private List deviceIds(int n) {
  return devices(n).collect { it.id.toString() }
}

private String deviceNames(List list) {
  return list.collect { it.displayName }.join(", ")
}

private String trackSwitchId(int n) {
  return "modelTrainController-" + app.id + "-track-" + n
}

private trackSwitch(int n) {
  return getChildDevice(trackSwitchId(n))
}

// Whether the track goes round again, and if not which setting stops it: "track 2 is not cycling through" (2026-12-14)
// could not be answered from the page.
private String cycleText(int n) {
  if (perpetual(n)) return "Runs whenever the master is on"
  if (stateOff(n)) return "Its State is Off: only a sensor or somebody turns it on, and it does not cycle"
  if (runSeconds(n) == 0) return "Does not repeat: its Run time is 0, which is run continuously"
  if (runIsCapped(n)) return "Does not repeat: its Run time is over the longest a track may stay on"
  String on = duration(runSeconds(n))
  if (restSeconds(n) == 0) return "Does not repeat: its Delay time is 0, so it runs once for " + on
  return "Repeats: on " + on + ", off " + duration(restSeconds(n))
}

private String duration(long seconds) {
  long minutes = seconds.intdiv(60)
  long rest = seconds % 60
  if (!rest) return minutes + (minutes == 1 ? " minute" : " minutes")
  return (minutes ? minutes + " min " : "") + rest + " s"
}

private String statusLine(int n) {
  String until = new Date(phaseEnds(n)).format("EEE h:mm a", location.timeZone)
  String text = "Off" + (saved(n, "offReason") ? " (" + saved(n, "offReason") + ")" : "") + ". " + cycleText(n)
  if (!trackComplete(n)) text = "Cannot run, it still needs " + whatIsMissing(n)
  else if (!trackSwitch(n)) text = "<b>No virtual device yet.</b> Click Save or Done to create it. If this stays, look in Logs"
  switch (phase(n)) {
    case "delay":
      text = "Delayed, starts " + until
      break
    case "running":
      text = endless(n) ? "<b>On</b>, until the master is turned off" : "<b>On</b>, until " + until + " at the latest. " + cycleText(n)
      break
    case "resting":
      text = "Off, runs again " + until
      break
  }
  return n + ". " + trackName(n) + ": " + text
}

// --- Sensors ----------------------------------------------------------------------------------------------------

// Contact sensors and relays, in a list of their own laid out as the tracks are (2026-12-15). Sensor 3's settings are
// s3_sensor1, s3_name1, s3_sensor2, s3_name2, s3_track and its times. A sensor never turns a device on itself: it starts,
// or turns on and off, the track it is given, so every off that protects a track protects it too.
private String sKey(int c, String name) {
  return "s" + c + "_" + name
}

private sSetting(int c, String name) {
  return settings[sKey(c, name)]
}

private List sensorList() {
  return (atomicState.sensors ?: []).collect { it as Integer }.sort()
}

private int openSensor() {
  int open = (atomicState.openSensor ?: 0) as Integer
  return sensorList().contains(open) ? open : 0
}

private String sensorTitle(int c) {
  return sSetting(c, "name1") ?: "Sensor #" + c
}

private void sensorButton(String button) {
  if (button == "sremoveAll") {
    atomicState.confirmSensorRemoveAll = true
    return
  }
  if (button == "sconfirmAll") {
    removeAllSensors()
    return
  }
  if (button == "skeepAll") return
  if (button == "sadd") {
    addSensor()
    return
  }
  String action = button.replaceAll("[0-9]", "")
  String number = button.replaceAll("[^0-9]", "")
  if (!number) return
  int c = number as Integer
  if (!sensorList().contains(c)) return
  atomicState.confirmSensorRemove = action == "sremove" ? c : 0
  switch (action) {
    case "sedit":
      atomicState.openSensor = c
      break
    case "sclose":
      atomicState.openSensor = 0
      break
    case "sconfirm":
      removeSensor(c)
      break
  }
}

private void addSensor() {
  List list = sensorList()
  if (!roomForMore() || list.any { !sensorComplete(it) }) return
  Integer c = (1..mostInAll()).find { !list.contains(it) }
  atomicState.sensors = list + [c]
  atomicState.openSensor = c
}

// A run the sensor has started carries on to its end: the track's own offs still cover it.
private void removeSensor(int c) {
  String name = sensorTitle(c)
  [1, 2].each { i ->
    if (sensorDevice(c, i)) {
      queueTileRemoval([sensorDevice(c, i).id.toString()])
      deleteChildDevice(sensorDeviceId(c, i))
    }
  }
  ["sensor1", "name1", "sensor2", "name2", "track", "delayMinutes", "delaySeconds", "runMinutes",
   "runSeconds", "afterCycle", "useHours", "fromTime", "toTime", "delay2Minutes", "delay2Seconds", "run2Minutes",
   "run2Seconds", "action2"].each { app.removeSetting(sKey(c, it)) }
  [1, 2].each { i ->
    atomicState[sKey(c, "lastReal" + i)] = null
    atomicState[sKey(c, "lastTrigger" + i)] = null
    atomicState[sKey(c, "map" + i)] = null
    atomicState[sKey(c, "seen" + i)] = null
    atomicState[sKey(c, "began" + i)] = null
  }
  mapForgetSensor(c)
  atomicState[sKey(c, "done")] = null
  atomicState[sKey(c, "held")] = null
  atomicState[sKey(c, "holding")] = null
  atomicState.sensors = sensorList().findAll { it != c }
  atomicState.openSensor = 0
  log.info "${name}: removed"
}

private void sensorSections(int c) {
  section("<b>Sensor #${c}</b>") {
    // First, under the heading (2026-12-16). Picked by virtual name, the name the owner knows them by on the
    // dashboards (2026-12-15).
    Map tracks = trackChoices()
    if (tracks) {
      input(name: sKey(c, "track"), type: "enum", title: "Track or device it controls", description: "Listed by virtual name",
            options: tracks, multiple: false, required: true, submitOnChange: true)
    } else {
      paragraph "<b>No track or device has a virtual device yet.</b> Set one up above and click Save or Done first."
    }
    Map first = freeSensorChoices(c, 1)
    if (first) {
      input(name: sKey(c, "sensor1"), type: "enum", title: "Sensor Device 1",
            description: "Sensors and relays another sensor uses are not listed", options: first, multiple: false,
            required: true, submitOnChange: true)
    } else {
      paragraph "<b>No contact sensor or relay is free.</b> Add one under Contact Sensors and Relays above."
    }
    input(name: sKey(c, "name1"), type: "text", title: "Virtual name for Sensor Device 1",
          description: "The name of its virtual device, which is added to your dashboards", required: true,
          submitOnChange: true)


    // Minutes and seconds side by side, each box labelled, under a heading of their own (2026-12-15). width is the
    // hub's 12-column grid; a narrow screen stacks them.
    paragraph "<b>Sensor Device 1 delay time</b>: how long after Sensor Device 1 is triggered the track or device turns on"
    input(name: sKey(c, "delayMinutes"), type: "number", title: "Minutes (0 to 480)", defaultValue: 0,
          range: "0..480", required: true, width: 3)
    input(name: sKey(c, "delaySeconds"), type: "number", title: "Seconds (0 to 59)", defaultValue: 0,
          range: "0..59", required: false, width: 3)
    paragraph "<b>Sensor Device 1 run time</b>: how long it then stays on"
    input(name: sKey(c, "runMinutes"), type: "number", title: "Minutes (0 to 480)", defaultValue: 1,
          range: "0..480", required: true, width: 3)
    input(name: sKey(c, "runSeconds"), type: "number", title: "Seconds (0 to 59)", defaultValue: 0,
          range: "0..59", required: false, width: 3)
    paragraph "A contact sensor is triggered when it closes or a relay when it turns on. Triggered again while the " +
              "track or device is running, its run time starts over. The master switch must be on."
    input(name: sKey(c, "afterCycle"), type: "enum", title: "State After its Cycle",
          description: "What Sensor Device 1's next trigger does once its delay and run are over", options: afterCycleChoices(),
          defaultValue: "new", multiple: false, required: true)
    paragraph "Still triggered when its run ends, as with a train stopped over it, counts as that next trigger. Continue " +
              "the Last Cycle goes back to the track's own cycle where it was. The trigger after that is a normal one again. " +
              "Stop the Cycle turns the track off as soon as the sensor's run is over, and its tiles show Stopped by and the sensor's name; " +
              "a train still over the sensor does not run the track until the sensor opens. Hold keeps the track on " +
              "when the run is over, until Sensor Device 2 is triggered: Off or Toggle then turns it off after Sensor Device 2's delay, and On after its delay and run. " +
              "Until that is done Sensor Device 1 is ignored. Turning the master switch off, or the longest run allowed under Everything Else, also ends it. " +
              "With no Sensor Device 2 chosen, Hold turns the track off."

    // Sensor Device 2 may be Sensor Device 1's own sensor (2026-12-16): its trigger is then Device 2's only while the
    // channel holds.
    input(name: sKey(c, "sensor2"), type: "enum", title: "Sensor Device 2 (optional)",
          description: "Turns the Device this Sensor Controls On or Off, or Toggles its Power State", options: freeSensorChoices(c, 2),
          multiple: false, required: false, submitOnChange: true)
    if (sSetting(c, "sensor2")) {
      input(name: sKey(c, "name2"), type: "text", title: "Virtual name for Sensor Device 2",
            description: "Its virtual device is not added to dashboards", required: true, submitOnChange: true)
      // On, Off or Toggle (2026-12-16); Toggle is what it always did.
      input(name: sKey(c, "action2"), type: "enum", title: "When Sensor Device 2 is triggered",
            options: device2Actions(), defaultValue: "toggle", multiple: false, required: true, submitOnChange: true)
    }
    // Always there, as Sensor Device 1's are (2026-12-16: "I don't see delay or run").
    paragraph "<b>Sensor Device 2 delay time</b>: how long after Sensor Device 2 is triggered the track or device " +
              "turns on or off"
    input(name: sKey(c, "delay2Minutes"), type: "number", title: "Minutes (0 to 480)", defaultValue: 0,
          range: "0..480", required: false, width: 3)
    input(name: sKey(c, "delay2Seconds"), type: "number", title: "Seconds (0 to 59)", defaultValue: 0,
          range: "0..59", required: false, width: 3)
    paragraph "<b>Sensor Device 2 run time</b>: how long a track it turns on then stays on; 0 runs the track's own " +
              "cycle. Off does not use it"
    input(name: sKey(c, "run2Minutes"), type: "number", title: "Minutes (0 to 480)", defaultValue: 0,
          range: "0..480", required: false, width: 3)
    input(name: sKey(c, "run2Seconds"), type: "number", title: "Seconds (0 to 59)", defaultValue: 0,
          range: "0..59", required: false, width: 3)
    if (sSetting(c, "sensor2")) {
      paragraph "On turns the track or device on, after Sensor Device 2's delay, and leaves one already on as it is. " +
                "Off turns it off, after the delay. Toggle turns it off if it is on, and on if it is off, each after the delay. Sensor Device 2 can be the same " +
                "sensor as Sensor Device 1: its trigger then counts as Sensor Device 2's only while the channel holds."
    }

    input(name: "sclose${c}".toString(), type: "button", title: "Close sensor #${c}")
    if (atomicState.confirmSensorRemove == c) {
      paragraph "Remove ${sensorTitle(c)}? This deletes its settings and its virtual devices."
      input(name: "sconfirm${c}".toString(), type: "button", title: "Yes, remove it")
      input(name: "skeep${c}".toString(), type: "button", title: "No, keep it")
    } else {
      input(name: "sremove${c}".toString(), type: "button", title: "Remove sensor #${c}")
    }
  }
}

private String sensorMissing(int c) {
  List missing = []
  if (!realSensor(c, 1)) missing << "Sensor Device 1"
  if (!sSetting(c, "name1")) missing << "a virtual name for Sensor Device 1"
  if (controlledTrack(c) == null) missing << "a track or device to control"
  if (sensorSeconds(c, "run", 1) == 0) missing << "a run time"
  if (sSetting(c, "sensor2") && !sSetting(c, "name2")) missing << "a virtual name for Sensor Device 2"
  return missing.join(", ")
}

private boolean sensorComplete(int c) {
  return sensorMissing(c) == ""
}

private String sensorStatus(int c) {
  String text = c + ". " + sensorTitle(c) + ": "
  if (!sensorComplete(c)) return text + "cannot work yet, it still needs " + sensorMissing(c)
  if (!sensorDevice(c, 1)) return text + "<b>No virtual device yet.</b> Click Save or Done to create it. If this stays, look in Logs"
  long delay = sensorSeconds(c, "delay", 0)
  text += sensorWord(realSensor(c, 1)) + ". " + (delay ? "After " + duration(delay) : "At once") + ", turns on " +
          trackSwitch(controlledTrack(c)).displayName + " for " + duration(sensorSeconds(c, "run", 1))
  if (afterCycleChoice(c) != "new") text += ". Triggered after that: " + afterCycleChoices()[afterCycleChoice(c)]
  if (realSensor(c, 2)) text += ". " + sSetting(c, "name2") + " " + ["on": "turns it on", "off": "turns it off",
                                                                         "toggle": "turns it on or off"][device2Action(c)]
  if (holding(c)) text += ". <b>Holding</b>, waiting for " + (sSetting(c, "name2") ?: "Sensor Device 2")
  return text
}

private String sensorWord(device) {
  if (isRelaySensor(device)) return device.displayName + " is " + (device.currentValue("switch") ?: "unknown")
  return device.displayName + " is " + (device.currentValue("contact") ?: "unknown")
}

private long sensorSeconds(int c, String name, long unsetMinutes) {
  def minutes = sSetting(c, name + "Minutes")
  def seconds = sSetting(c, name + "Seconds")
  // Held to the page's limits, 480 minutes and 59 seconds, should a value saved before them be larger.
  long m = Math.max(0L, Math.min(480L, minutes == null ? unsetMinutes : minutes as Long))
  long sec = Math.max(0L, Math.min(59L, seconds == null ? 0L : seconds as Long))
  return m * 60 + sec
}

// Contact sensors and relays together, the app's own devices left out. A device in both lists counts as a contact sensor.
private List sensorPool() {
  List own = getChildDevices().collect { it.id.toString() }
  List found = []
  ((settings.allSensors ?: []) + (settings.allSensorRelays ?: [])).each { device ->
    if (device != null && !own.contains(device.id.toString()) && !found.any { it.id == device.id }) found << device
  }
  return found
}

private boolean isRelaySensor(device) {
  return !(settings.allSensors ?: []).any { it?.id?.toString() == device.id.toString() }
}

private boolean isClosed(device) {
  return isRelaySensor(device) ? device.currentValue("switch") == "on" : device.currentValue("contact") == "closed"
}

private realSensor(int c, int i) {
  String id = sSetting(c, "sensor" + i)?.toString()
  return id ? sensorPool().find { it.id.toString() == id } : null
}

// A sensor or relay is in one place only: its own slot, and no other.
private Map freeSensorChoices(int c, int i) {
  List taken = []
  sensorList().each { other ->
    if (other != c) [1, 2].each { j -> taken << sSetting(other, "sensor" + j)?.toString() }
  }
  return sensorPool().findAll { !taken.contains(it.id.toString()) }.collectEntries { [(it.id.toString()): it.displayName] }
}

private Map trackChoices() {
  return trackList().findAll { trackSwitch(it) }.collectEntries { [(it.toString()): trackSwitch(it).displayName] }
}

private Integer controlledTrack(int c) {
  String chosen = sSetting(c, "track")?.toString()
  return trackList().find { it.toString() == chosen && trackSwitch(it) }
}

private String sensorDeviceId(int c, int i) {
  return "modelTrainController-" + app.id + "-sensor-" + c + "-" + i
}

private sensorDevice(int c, int i) {
  return getChildDevice(sensorDeviceId(c, i))
}

// Each sensor has a virtual device named as the owner chose, showing it as open or closed. The name on the page wins
// over one given on the device's own page, as it is the name the owner asked to give (2026-12-15).
private void setUpSensor(int c) {
  if (!sensorComplete(c)) {
    log.warn "${sensorTitle(c)}: not set up yet, it still needs ${sensorMissing(c)}"
    return
  }
  [1, 2].each { i ->
    def real = realSensor(c, i)
    def device = sensorDevice(c, i)
    String name = sSetting(c, "name" + i)
    if (!real) {
      // Sensor 2 has been taken away.
      if (device) deleteChildDevice(sensorDeviceId(c, i))
      return
    }
    if (!device) {
      try {
        device = addChildDevice("modelTrainController", "Model Train Controller Contact Sensor", sensorDeviceId(c, i),
                                [name: name, label: name, isComponent: false])
      } catch (Exception e) {
        atomicState.driverMissing = true
        log.error "${sensorTitle(c)}: could not create a virtual device. Is the driver Model Train Controller " +
                  "Contact Sensor installed under Drivers Code? ${e.message}"
        return
      }
      log.info "${sensorTitle(c)}: created its virtual device, ${name}"
    } else if (device.label != name) {
      device.setLabel(name)
    }
    matchName(device, name)
    // Given a different sensor, its tile goes back on the dashboards even if it was deleted from them (2026-12-15).
    String realId = real.id.toString()
    String before = atomicState[sKey(c, "lastReal" + i)]
    if (before != null && before != realId) forgetTiles(device.id.toString())
    atomicState[sKey(c, "lastReal" + i)] = realId
    // One sensor serving as both devices is subscribed to once: the handler gives the trigger to one of them.
    if (i == 1 || realSensor(c, 1)?.id != real.id) subscribe(real, isRelaySensor(real) ? "switch" : "contact", "sensorHandler")
    showSensor(c, i)
  }
}

private void showSensor(int c, int i) {
  def real = realSensor(c, i)
  // With the master off a sensor does not answer its device at all (2026-12-17): its virtual device stays open.
  if (real) sensorDevice(c, i)?.sendEvent(name: "contact", value: masterIsOn() && isClosed(real) ? "closed" : "open")
  if (i == 1) showSensorLight(c)
}

// The light on sensor 1's dashboard tile (2026-12-15): red until the sensor is triggered, yellow during the sensor's delay,
// green during the sensor's run, with the time left in the delay or the run under it ("if possible add a timer to each").
// It first followed the track whatever started it, and went yellow when the master's start began the track's own Start
// Delay; it now shows only the sensor's own cycle. Like a track's tile it is a small page of the app's own, so the
// browser counts the seconds and the hub sends an event only when the track changes.
private void showSensorLight(int c) {
  def device = sensorDevice(c, 1)
  if (!device) return
  device.sendEvent(name: "tile", value: sensorTileFrame(c))
}

// The track's phase if the sensor started it, and "off" if it is off or running a cycle of its own.
private String sensorPhase(int c) {
  Integer n = controlledTrack(c)
  if (n == null) return "off"
  if (phase(n) == "delay" && saved(n, "sensorDelay") != null) return "delay"
  if (phase(n) == "running" && sensorRun(n) != null) return "running"
  return "off"
}

private String sensorTileFrame(int c) {
  String token = atomicState.accessToken
  if (!token) return "Turn on OAuth for Model Train Controller in Apps Code"
  Integer n = controlledTrack(c)
  String current = sensorPhase(c)
  Map next = current == "off" ? null : nextChange(n)
  String version = (current + next?.at + next?.to + sensorStopped(c) + sensorTitle(c) + sensorTriggered(c) +
                    sensorDevice(c, 1)?.displayName + offRed() + holding(c) + appVersion() + sensorColour() +
                    sensorRunsTo(c, current, next?.to)).hashCode().toString()
  // Over the whole tile, its padding and title too, so the colour fills it (2026-12-16); the name is drawn inside.
  return "<div style='position:absolute;top:0;left:0;right:0;bottom:0'><iframe src='/apps/api/" + app.id + "/sensor/" + c +
         "?access_token=" + token + "&amp;v=" + version +
         "' style='position:absolute;top:0;left:0;height:100%;width:100%;border:none'></iframe></div>"
}

// What sensor 1 itself says now, closed or a relay on, read past the hub's cache: the tile's background shows it
// (2026-12-16: "based on the actual device state"), whatever the app is doing with the track.
private boolean sensorTriggered(int c) {
  def real = realSensor(c, 1)
  if (!real || !masterIsOn()) return false
  return isRelaySensor(real) ? real.currentValue("switch", true) == "on" : real.currentValue("contact", true) == "closed"
}

private boolean sensorStopped(int c) {
  Integer n = controlledTrack(c)
  return n != null && stoppedBySensor(n) && (saved(n, "stoppedBy") as Integer) == c
}

private Integer requestedSensor() {
  String c = params.c
  return sensorList().find { it.toString() == c && sensorDevice(it, 1) }
}

// What Sensor Device 1's run counts down to (2026-12-17: "it should say 2:10 to <State After its Cycle>"): the choice
// for its next trigger. A run of Device 2's only puts the track back, so it still counts down to Off.
private String sensorRunsTo(int c, String current, String to) {
  Integer n = controlledTrack(c)
  if (current != "running" || n == null || saved(n, "sensorFromDevice") == 2) return to
  return afterCycleChoices()[afterCycleChoice(c)] ?: to
}

// The phase, and the time left in it: a delay counts down to on, a run to off. A run with no end has no time.
private String sensorTileJson(int c) {
  Integer n = controlledTrack(c)
  String current = sensorPhase(c)
  // Only the sensor's own cycle is counted down (2026-12-17: the owner chose this over the track's next change).
  Map next = current == "off" ? null : nextChange(n)
  Long left = next ? (next.at as Long) - now() : null
  return groovy.json.JsonOutput.toJson([phase: current, left: left, to: sensorRunsTo(c, current, next?.to), master: masterIsOn(), stopped: sensorStopped(c) ? sensorTitle(c) : null,
                                        triggered: sensorTriggered(c), name: sensorDevice(c, 1)?.displayName,
                                        holding: holding(c)])
}

def sensorTileState() {
  Integer c = requestedSensor()
  if (c == null) return render(status: 404, contentType: "text/plain", data: "No such sensor")
  return render(status: 200, contentType: "application/json", data: sensorTileJson(c))
}

// The light is a push button (2026-12-18): a press does what the sensor's own trigger would, under the same rules. While
// the channel holds it is the trigger being waited for, Device 2's, even where that is another sensor.
def sensorTilePressed() {
  Integer c = requestedSensor()
  if (c == null) return render(status: 404, contentType: "text/plain", data: "No such sensor")
  log.info "${sensorTitle(c)}: pressed on its dashboard tile"
  if (!masterIsOn()) log.info "${sensorTitle(c)}: ignored, the master switch is off"
  else if (sensorComplete(c)) sensorActs(c, 1, [holding(c) ? 2 : 1], "its tile")
  return render(status: 200, contentType: "application/json", data: sensorTileJson(c))
}

def sensorTilePage() {
  Integer c = requestedSensor()
  if (c == null) return render(status: 404, contentType: "text/plain", data: "No such sensor")
  return render(status: 200, contentType: "text/html", data: sensorTileHtml().replace("SENSOR_STATE", sensorTileJson(c)).replace("OFF_RED", offRed()).replace("SENSOR_COLOUR", sensorColour()))
}

// The word goes under the light as well as the colour, for anyone who cannot tell red from green.
private String sensorTileHtml() {
  return '''<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Sensor</title>
<style>
  html, body { height: 100%; margin: 0; background: transparent; overflow: hidden; }
  /* Near the top of the tile, not its middle, with the text close under it and smaller (2026-12-17). */
  body { display: flex; flex-direction: column; align-items: center; justify-content: flex-start; gap: 4px;
         padding-top: 8px; box-sizing: border-box;
         font-family: Roboto, Arial, sans-serif; color: #fff; text-shadow: 0 1px 2px #000, 0 0 3px #000; }
  #name { position: absolute; left: 0; right: 0; bottom: 0; padding: 0 4px 3px; font-size: 13px; line-height: 1.2;
          text-align: center; white-space: normal; overflow-wrap: anywhere; }
  /* Half the size it was (2026-12-17). */
  #light { width: 30px; height: 30px; padding: 0; box-sizing: border-box; flex: none; border-radius: 50%;
           border: 2px solid #fff; background: OFF_RED; box-shadow: 0 0 6px OFF_RED; cursor: pointer;
           transition: background .2s, box-shadow .2s, transform .1s; }
  /* A push button (2026-12-18): it gives a little when pressed. */
  #light:active { transform: scale(.85); }
  #light:focus-visible { outline: 3px solid #8ab4f8; outline-offset: 2px; }
  #light:disabled { opacity: .6; }
  #time { font-size: 13px; font-weight: 500; min-height: 16px; white-space: nowrap;
          font-variant-numeric: tabular-nums; }
  /* "Stopped by" and a sensor's name is longer than a countdown (2026-12-16): smaller, and wrapped if need be. */
  /* A countdown to a State After its Cycle such as Continue the Last Cycle (2026-12-17) wraps at the same size. */
  #time.wrap { white-space: normal; text-align: center; max-width: 95%; line-height: 15px; }
  #time.long { font-size: 10px; line-height: 12px; white-space: normal; text-align: center; max-width: 95%;
               overflow-wrap: anywhere; }
</style>
</head>
<body>
<button id="light" type="button" aria-label="Trigger the sensor"></button>
<div id="time"></div>
<div id="name"></div>
<script>
  var state = SENSOR_STATE;
  var received = Date.now();
  var asked = Date.now();
  var light = document.getElementById("light");
  var names = document.getElementById("name");
  var time = document.getElementById("time");
  var looks = { running: ["#2e9e4f", "On"], delay: ["#f2c200", "Delay"], off: ["OFF_RED", "Off"] };

  function two(number) { return (number < 10 ? "0" : "") + number; }

  function clock(seconds) {
    var hours = Math.floor(seconds / 3600);
    var minutes = Math.floor(seconds / 60) % 60;
    return (hours ? hours + ":" + two(minutes) : minutes) + ":" + two(seconds % 60);
  }

  function secondsLeft() {
    return Math.max(0, Math.ceil((state.left - (Date.now() - received)) / 1000));
  }

  // The dashboard's own tile around this page (2026-12-17): its grey still showed on the right and bottom, past the box
  // the page is in. The page and the dashboard are both the hub's, so the page can reach its tile and colour it, and
  // let itself cover the tile. Done on every draw, as the dashboard may set the tile's style again. Where the
  // dashboard is elsewhere, as with a cloud link, the browser refuses, and the dashboard's CSS has to do.
  function fillTile(colour) {
    try {
      var frame = window.frameElement;
      var tile = frame && frame.closest(".tile");
      if (!tile) return;
      tile.style.setProperty("position", "relative", "important");
      tile.style.setProperty("padding", "0", "important");
      tile.style.setProperty("background", colour, "important");
      tile.style.setProperty("box-shadow", "none", "important");
      tile.style.setProperty("border-color", colour, "important");
      Array.prototype.forEach.call(tile.querySelectorAll(".tile-contents, .tile-primary"), function (box) {
        box.style.setProperty("position", "static", "important");
      });
      var title = tile.querySelector(".tile-title");
      if (title) title.style.setProperty("visibility", "hidden", "important");
      // The same device's other tiles on this dashboard, such as a track's Dimmer tile (2026-12-18: "Color the dimmer
      // tiles too"), found by the device's name in their titles: a tile's number can change, its title does not.
      var name = (state.name || "").trim();
      if (!name) return;
      Array.prototype.forEach.call(tile.ownerDocument.querySelectorAll(".tile"), function (other) {
        var heading = other === tile ? null : other.querySelector(".tile-title");
        if (heading && heading.textContent.trim() === name) other.style.setProperty("background", colour, "important");
      });
    } catch (e) {}
  }

  function draw() {
    var look = looks[state.phase] || looks.off;
    // The sensor itself: dark green while it is triggered, red while it is not (2026-12-16), that red the same as every
    // other on the tiles.
    // Not triggered, the colour chosen for the tiles, as the tracks' are (2026-12-17; it was red).
    document.body.style.background = state.triggered ? "#347739" : "SENSOR_COLOUR";
    fillTile(state.triggered ? "#347739" : "SENSOR_COLOUR");
    names.textContent = state.name || "";
    light.style.background = look[0];
    light.style.boxShadow = "0 0 6px " + look[0];
    light.setAttribute("aria-label", "Trigger the sensor, now " + look[1]);
    time.className = state.stopped ? "long" : (state.to && state.to.length > 4 ? "wrap" : "");
    if (state.stopped) time.textContent = "Stopped by " + state.stopped;
    else if (state.holding && state.left == null) time.textContent = "Holding";
    else if (state.left != null && state.to) time.textContent = clock(secondsLeft()) + " to " + state.to;
    else time.textContent = state.master ? look[1] : "Master is off";
  }

  function ask(path, method) {
    asked = Date.now();
    return fetch(location.pathname + path + location.search, { method: method, cache: "no-store" })
      .then(function (reply) {
        if (!reply.ok) throw new Error(reply.status);
        return reply.json();
      })
      .then(function (answer) {
        state = answer;
        received = Date.now();
        draw();
      });
  }

  light.onclick = function () {
    light.disabled = true;
    ask("/press", "POST")
      .catch(function () { time.textContent = "No answer from the hub"; })
      .then(function () { light.disabled = false; });
  };

  // The dashboard reloads this page when the track changes. Asking as well covers a change it did not hear about:
  // every 5 seconds once the time is up, otherwise once a minute.
  setInterval(function () {
    if (light.disabled) return;
    var wait = state.left != null && secondsLeft() === 0 ? 5000 : 60000;
    if (!document.hidden && Date.now() - asked > wait) ask("/state", "GET").catch(function () {});
    draw();
  }, 1000);
  draw();
</script>
</body>
</html>'''
}

def sensorHandler(evt) {
  String id = evt.deviceId.toString()
  sensorList().each { c ->
    List slots = [1, 2].findAll { realSensor(c, it)?.id?.toString() == id }
    if (!slots) return
    slots.each { showSensor(c, it) }
    def real = realSensor(c, slots[0])
    boolean triggered = isRelaySensor(real) ? evt.value == "on" : evt.value == "closed"
    if (slots.contains(1) && !triggered) atomicState[sKey(c, "held")] = null
    // The master off (2026-12-17): the sensor ignores its device, Device 2's off and toggle included.
    if (!masterIsOn()) {
      if (triggered && logEnable) log.debug "${sensorTitle(c)}: ${evt.displayName} was triggered, ignored with the master switch off"
      return
    }
    // For the map, whatever the app makes of the trigger: a train went by (2026-12-29).
    // The moment it leaves counts too (2026-12-30), as a signal stays red for a while after that, and not after it came.
    slots.each {
      Long seen = atomicState[sKey(c, "seen" + it)] as Long
      if (triggered && (seen == null || now() - seen > mapClearing(c + "-" + it))) atomicState[sKey(c, "began" + it)] = now()
      atomicState[sKey(c, "seen" + it)] = now()
    }
    if (!triggered || !sensorComplete(c) || !sensorDevice(c, 1)) return
    // One sensor as both devices (2026-12-16): Device 2's while the channel holds, otherwise Device 1's.
    sensorActs(c, slots[0] as Integer, slots.size() > 1 ? [holding(c) ? 2 : 1] : slots, evt.displayName)
  }
}

// One trigger, from the sensor itself or a press of its tile. slot is the device it came from, acting what it counts as.
private void sensorActs(int c, int slot, List acting, String what) {
  // One magnet can close a contact twice within a third of a second (the owner's log, 2026-12-18). The second must not
  // count as a trigger of its own: after a Device 2 that had only to turn off, it would start Device 1 again.
  String lastKey = sKey(c, "lastTrigger" + slot)
  long since = now() - ((atomicState[lastKey] ?: 0) as Long)
  if (since >= 0 && since < 2000) {
    log.info "${sensorTitle(c)}: ${what} was triggered again within 2 seconds, ignored as the same pass"
    return
  }
  atomicState[lastKey] = now()
  // As with the tracks, one failure must not stop the rest.
  try {
    acting.each { i ->
      if (i == 1) sensorStarts(c)
      else sensorToggles(c)
    }
  } catch (Exception e) {
    log.error "${sensorTitle(c)}: could not act on ${what}: ${e.message}"
  }
}

// Sensor 1 (2026-12-15): its delay time, then its run time, then off.
private void sensorStarts(int c) {
  Integer n = controlledTrack(c)
  String reason = sSetting(c, "name1") + " was triggered"
  if (!masterIsOn()) {
    log.info "${trackName(n)}: ${reason}, but the master switch is off"
    return
  }
  if (stoppedBySensor(n)) {
    log.info "${trackName(n)}: ${reason}, but it was stopped by ${stoppedByName(n)}"
    return
  }
  if (holding(c)) {
    log.info "${trackName(n)}: ${reason}, but ${sensorTitle(c)} is holding for " + (sSetting(c, "name2") ?: "Sensor Device 2")
    return
  }
  if (bothUnderWay(c, n)) {
    log.info "${trackName(n)}: ${reason}, but ${sensorTitle(c)} is not done until Sensor Device 2 has been triggered and is done"
    return
  }
  // Stopped by its own trigger and not yet opened: a contact may report closed again with the train still over it.
  if (atomicState[sKey(c, "held")]) {
    log.info "${trackName(n)}: ${reason}, but it stopped the cycle and has not opened since"
    return
  }
  // Its cycle is over: this trigger does what the owner chose for it. A new cycle is the normal trigger below.
  if (atomicState[sKey(c, "done")] && !(afterCycleChoice(c) in ["new", "hold"])) {
    afterCycle(c, n, reason)
    return
  }
  atomicState[sKey(c, "done")] = null
  long run = sensorSeconds(c, "run", 1)
  if (phase(n) == "running") {
    // A run of the track's own is left as it was going to go. One of a sensor's starts its run time over.
    if (sensorRun(n) == null) {
      log.info "${trackName(n)}: ${reason}, but it is already running"
      return
    }
    save(n, "sensorRun", run)
    save(n, "sensorFrom", c)
    save(n, "sensorFromDevice", null)
    startRun(n, reason + ", starting its run time over")
    return
  }
  // Where the track was, to go back to when the sensor is done with it. Kept from the first trigger, as a second during
  // the sensor's delay would otherwise record the sensor's own delay.
  if (saved(n, "beforeSensor") == null) {
    save(n, "beforeSensor", [phase: phase(n), started: saved(n, "phaseStarted")])
  }
  startSensorCycle(c, n, reason)
}

// The sensor's delay, then its run. sensorFrom says which sensor it was, so the end of the run can look at it again.
private void startSensorCycle(int c, int n, String reason) {
  long delay = sensorSeconds(c, "delay", 0)
  save(n, "sensorDelay", delay)
  save(n, "sensorRun", sensorSeconds(c, "run", 1))
  save(n, "sensorFrom", c)
  save(n, "sensorFromDevice", null)
  if (delay > 0) {
    setPhase(n, "delay")
    armPhaseTimer(n)
    turnOff(n)
    showTrack(n)
    log.info "${trackName(n)}: waiting ${duration(delay)} to start (${reason})"
  } else {
    startRun(n, reason)
  }
}

// Sensor Device 2 (2026-12-15): off if it is on, on if it is off. On waits its own delay and runs its own run time
// (2026-12-16), or the track's own run with none.
private void sensorToggles(int c) {
  Integer n = controlledTrack(c)
  String reason = sSetting(c, "name2") + " was triggered"
  // Any trigger of Device 2 ends the channel's hold.
  boolean held = holding(c)
  if (held) {
    atomicState[sKey(c, "holding")] = null
    log.info "${sensorTitle(c)}: no longer holding (${reason})"
    showSensorLight(c)
  }
  boolean ownWait = phase(n) == "delay" && saved(n, "sensorFrom") == c && saved(n, "sensorFromDevice") == 2
  boolean on = phase(n) == "running" || ownWait
  String action = device2Action(c)
  // After a hold Toggle is an off, even if somebody has already turned the track off by hand. On keeps it on for Device
  // 2's run time as well, and then off: once the hold is over nothing else would turn it off.
  if (held && action == "toggle") action = "off"
  if (stoppedBySensor(n)) {
    log.info "${trackName(n)}: ${reason}, but it was stopped by ${stoppedByName(n)}"
  } else if (held && action == "on" && on) {
    offAfterDelay(c, n, reason, sensorSeconds(c, "run2", 0))
  } else if (action == "off") {
    if (phase(n) != "off") offAfterDelay(c, n, reason, 0)
    else log.info "${trackName(n)}: ${reason}, it is already off"
  } else if (on) {
    if (action == "toggle") offAfterDelay(c, n, reason, 0)
    else log.info "${trackName(n)}: ${reason}, it is already on"
  } else if (masterIsOn()) {
    startDevice2(c, n, reason)
  } else {
    log.info "${trackName(n)}: ${reason}, but the master switch is off"
  }
}

// Sensor Device 2's own delay and run (2026-12-16). A run time of 0 is the track's own run, as the toggle was before.
private void startDevice2(int c, int n, String reason) {
  long delay = sensorSeconds(c, "delay2", 0)
  long run = sensorSeconds(c, "run2", 0)
  if (saved(n, "beforeSensor") == null) {
    save(n, "beforeSensor", [phase: phase(n), started: saved(n, "phaseStarted")])
  }
  save(n, "sensorDelay", delay > 0 ? delay : null)
  save(n, "sensorRun", run > 0 ? run : null)
  save(n, "sensorFrom", c)
  save(n, "sensorFromDevice", 2)
  if (delay > 0) {
    setPhase(n, "delay")
    armPhaseTimer(n)
    turnOff(n)
    showTrack(n)
    log.info "${trackName(n)}: waiting ${duration(delay)} to start (${reason})"
  } else {
    startRun(n, reason)
  }
}

private Map device2Actions() {
  return ["on": "On", "off": "Off", "toggle": "Toggle"]
}

private String device2Action(int c) {
  return sSetting(c, "action2") ?: "toggle"
}

// Off after Sensor Device 2's delay (2026-12-16). A running track has its run end then, by making the rest of it a
// sensor's run with nothing to go back to; anything else goes off at once.
private void offAfterDelay(int c, int n, String reason, long extra) {
  long delay = sensorSeconds(c, "delay2", 0) + extra
  if (delay == 0 || phase(n) != "running") {
    stopTrack(n, reason)
    return
  }
  long ran = (now() - ((saved(n, "phaseStarted") ?: now()) as Long)).intdiv(1000)
  save(n, "beforeSensor", null)
  save(n, "sensorRun", ran + delay)
  save(n, "sensorFrom", c)
  save(n, "sensorFromDevice", 2)
  armPhaseTimer(n)
  showTrack(n)
  log.info "${trackName(n)}: turning off in ${duration(delay)} (${reason})"
}

// Hold (2026-12-16): when Sensor Device 1's run is over the track stays on (2026-12-18), and Device 1 is ignored, until
// Device 2 is triggered. The master turned off or on ends it too, and so does the longest run allowed.
private boolean holding(int c) {
  // Changing the setting away from Hold ends it as well, or the track would stay held with nothing on the page to say so.
  return atomicState[sKey(c, "holding")] == true && afterCycleChoice(c) == "hold"
}

// With Hold and a Sensor Device 2, the two make one cycle (2026-12-18: "don't fire it again until after the 2nd sensor is
// triggered and done"): Device 1 fires once, and not again during its own delay and run, the hold, or Device 2's delay
// and run. One sensor as both devices otherwise started over while Device 2 was still at work, its trigger being
// Device 1's again once the hold had ended. A track turned off clears sensorFrom, so it can never be left waiting.
private boolean bothUnderWay(int c, int n) {
  if (afterCycleChoice(c) != "hold" || !realSensor(c, 2)) return false
  return phase(n) in ["delay", "running"] && saved(n, "sensorFrom") == c
}

// No schedule starts a track a sensor is holding. The owner's hand still can, and the master ends the hold.
private boolean heldBySensor(int n) {
  return sensorList().any { holding(it) && controlledTrack(it) == n }
}

// On, and kept on by a sensor's hold.
private boolean heldOn(int n) {
  if (phase(n) != "running" || sensorRun(n) == null) return false
  return sensorList().any { holding(it) && controlledTrack(it) == n && saved(n, "sensorFrom") == it }
}

// The run goes on, made as long as a run may be, so that a Device 2 that never comes still leaves it with an off. With
// no Device 2 to end it the track goes off instead.
private void startHold(int c, int n) {
  if (!realSensor(c, 2)) {
    atomicState[sKey(c, "holding")] = true
    stopTrack(n, "holding, with no Sensor Device 2 to wait for")
    return
  }
  save(n, "beforeSensor", null)
  save(n, "sensorRun", maxRunSeconds())
  atomicState[sKey(c, "holding")] = true
  armPhaseTimer(n)
  showTrack(n)
  log.info "${trackName(n)}: staying on, ${sensorTitle(c)} is holding for ${sSetting(c, "name2") ?: "Sensor Device 2"}"
}

// --- Master switch and logging -------------------------------------------------------------------------------

private String masterId() {
  return "modelTrainController-master-" + app.id
}

private masterSwitch() {
  return getChildDevice(masterId())
}

// A master switch that has been deleted reads as off: off is the safe answer when there is no answer.
private boolean masterIsOn() {
  return masterSwitch()?.currentValue("switch", true) == "on"
}

private String masterName() {
  return settings.masterName?.trim() ?: defaultMasterName()
}

// The owner's choice for a new install (2026-12-14). One already installed keeps the name it was given.
private String defaultMasterName() {
  return "Virtual - Trains Master Switch"
}

private String masterStatus() {
  if (!masterSwitch()) return "created when you click Save or Done"
  return masterIsOn() ? "On" : "Off"
}

private void debug(String message) {
  if (settings.logEnable) log.debug message
}
