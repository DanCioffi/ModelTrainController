/**
 * Train Operations Track - one track, added from the Train Operations app.
 *
 * A track is always in one of four phases, kept in atomicState.phase (2026-12-14):
 *   off      - not running, and nothing pending
 *   delay    - waiting out the start delay
 *   running  - the devices are on; the only phase in which they are
 *   resting  - between runs, waiting to run again
 * The track's virtual switch is on in "running" and off in the other three.
 *
 * Everything saved goes in atomicState, never state: timers and the parent's minute check can overlap, and the two
 * share one store, so a late save of state could undo a phase change.
 */
definition(
  name: "Train Operations Track",
  namespace: "trainops",
  author: "Train Operations",
  description: "One track. Add it from the Train Operations app.",
  category: "Convenience",
  parent: "trainops:Train Operations",
  iconUrl: "",
  iconX2Url: ""
)

preferences {
  page(name: "trackPage")
}

def trackPage() {
  dynamicPage(name: "trackPage", title: "Track", install: true, uninstall: true) {
    section("<b>Track</b>") {
      label title: "Track name", required: true
      // The app cannot turn off a device that is no longer selected, so the list is locked while the track runs.
      if (phase() == "running") {
        paragraph "Running now: ${trackDevices().collect { it.displayName }.join(', ')}. " +
                  "Stop the track to change its devices."
        input "stopNow", "button", title: "Stop this track"
      } else {
        input "trackDevices", "capability.switch", title: "Switches, relays or motor controls on this track",
              multiple: true, required: true, submitOnChange: true
        List others = parent.sharedWith(app.id.toString(), deviceIds())
        if (others) {
          paragraph "<b>Warning:</b> a device here is also used by ${others.join(', ')}. " +
                    "Each device should belong to one track only."
        }
      }
    }
    section("<b>When the track starts</b>") {
      paragraph "A track starts when the master switch is turned on or, if it has a schedule, when the schedule begins."
      input "startStatus", "enum", title: "Start status", options: ["On", "Delay", "Off", "Not Set"],
            defaultValue: "Not Set", required: true, submitOnChange: true
      if (settings.startStatus == "Delay") {
        input "startDelayMinutes", "number", title: "Minutes to wait before turning on",
              defaultValue: 5, range: "0..1440", required: true
      }
    }
    section("<b>Run and delay times</b>") {
      input "runMinutes", "number", title: "Run time in minutes (0 = run continuously)",
            defaultValue: 0, range: "0..10080", required: true
      input "restMinutes", "number", title: "Delay time in minutes, off before running again (0 = run once, then stay off)",
            defaultValue: 0, range: "0..10080", required: true
    }
    section("<b>Schedule</b>") {
      input "scheduleEnable", "bool", title: "Run this track on a schedule", defaultValue: false, submitOnChange: true
      if (settings.scheduleEnable) {
        boundaryInputs("start", "Begin at")
        boundaryInputs("end", "End at")
        input "days", "enum", title: "Only on these days (none = every day)", options: dayNames(), multiple: true
        paragraph "The master switch must be on for the schedule to run. An end earlier than the beginning means the next day."
      }
    }
    section("<b>Status</b>") {
      paragraph statusLine()
    }
  }
}

private void boundaryInputs(String which, String title) {
  String typeName = which + "Type"
  input typeName, "enum", title: title, options: ["time": "A set time", "sunset": "Sunset", "sunrise": "Sunrise"],
        defaultValue: "time", required: true, submitOnChange: true
  if ((settings[typeName] ?: "time") == "time") {
    input which + "Time", "time", title: "Time", required: true
  } else {
    input which + "Offset", "number", title: "Minutes after (use a minus sign for before)",
          defaultValue: 0, range: "-720..720"
  }
}

def appButtonHandler(String button) {
  if (button == "stopNow") stopTrack("stopped from the track's page")
}

// --- Lifecycle -------------------------------------------------------------------------------------------------

def installed() {
  initialize()
}

def updated() {
  unsubscribe()
  unschedule()
  initialize()
  resumeAfterSave()
}

def initialize() {
  if (!trackSwitch()) {
    addChildDevice("hubitat", "Virtual Switch", trackSwitchId(),
                   [name: "Train Operations Track", label: app.label, isComponent: false])
    log.info "${app.label}: created its virtual switch"
    if (phase() != "running") trackSwitch().off()
  }
  // Follow a rename of the track, but leave alone a label the owner has changed on the device itself.
  if (atomicState.trackName && atomicState.trackName != app.label && trackSwitch().label == atomicState.trackName) {
    trackSwitch().setLabel(app.label)
  }
  atomicState.trackName = app.label
  warnOfRemovedDevices()
  subscribe(trackSwitch(), "switch", "trackSwitchHandler")
}

def uninstalled() {
  stopTrack("track was removed")
  getChildDevices().each { device -> deleteChildDevice(device.deviceNetworkId) }
}

// Clicking Done on a track that is mid-run must not restart it: it carries on, timed by the settings as they are now.
private void resumeAfterSave() {
  String current = phase()
  if (atomicState.windowOpen) armWindowEnd()
  if (current == "off") return

  if (!parent.masterIsOn()) {
    shutDown("master switch is off")
  } else if (!allowedNow()) {
    stopTrack("outside its schedule")
  } else if (current == "delay" && settings.startStatus != "Delay") {
    beginTrack("start status changed")
  } else if (current == "resting" && restSeconds() == 0) {
    stopTrack("no longer set to run again")
  } else {
    armPhaseTimer()
  }
}

// The page locks the list during a run, but a run can begin while the page is open. Nothing here can turn off a
// device that has been deselected, so say so where the owner will see it.
private void warnOfRemovedDevices() {
  Map before = atomicState.deviceNames ?: [:]
  List selected = deviceIds()
  if (phase() == "running") {
    before.each { id, name ->
      if (!selected.contains(id.toString())) {
        log.warn "${app.label}: ${name} was removed while the track was running. Check that it is off."
      }
    }
  }
  atomicState.deviceNames = trackDevices().collectEntries { [(it.id.toString()): it.displayName] }
}

// --- Called by the parent --------------------------------------------------------------------------------------

void masterTurnedOn() {
  if (settings.scheduleEnable) {
    // Forget the window last seen, so one that is already open counts as just opening.
    atomicState.windowOpen = false
    checkWindow()
  } else {
    beginTrack("master switch is on")
  }
}

void shutDown(String reason) {
  atomicState.windowOpen = false
  unschedule("windowEnded")
  stopTrack(reason)
}

void everyMinute(boolean masterOn) {
  // A track whose page was opened but never saved is not a track yet, and has no business turning anything off.
  if (app.getInstallationState() != "COMPLETE") return

  if (!masterOn) {
    if (phase() != "off") shutDown("master switch is off")
  } else {
    checkWindow()
    // Half a minute's grace leaves the ordinary case to the track's own timer.
    if (phase() != "off" && now() > phaseEnds() + 30000) {
      log.warn "${app.label}: its timer did not fire, so the minute check is ending the ${phase()} phase"
      phaseEnded()
    }
  }
  repeatOff()
}

List deviceIds() {
  return trackDevices().collect { it.id.toString() }
}

String statusLine() {
  String until = new Date(phaseEnds()).format("EEE h:mm a", location.timeZone)
  String text = "Off"
  switch (phase()) {
    case "delay":
      text = "Delayed, starts ${until}"
      break
    case "running":
      text = "<b>On</b>, until ${until} at the latest"
      break
    case "resting":
      text = "Off, runs again ${until}"
      break
  }
  return "${app.label ?: 'New track'}: ${text}".toString()
}

// --- Events and timers ----------------------------------------------------------------------------------------

// Turning the virtual switch by hand is the manual override. The app turns it too, and always sets the phase first,
// so a switch that already agrees with the phase was turned by the app and is ignored.
def trackSwitchHandler(evt) {
  // An event can arrive after the switch has moved on again. Only where it is now counts.
  if (trackSwitch()?.currentValue("switch", true) != evt.value) return

  boolean running = phase() == "running"
  if (evt.value == "on" && !running) {
    if (parent.masterIsOn()) {
      startRun("turned on by hand")
    } else {
      log.info "${app.label}: cannot be turned on while the master switch is off"
      trackSwitch().off()
    }
  } else if (evt.value == "off" && running) {
    stopTrack("turned off by hand")
  }
}

def phaseEnded() {
  // A timer left over from an earlier phase must not cut this one short.
  if (now() < phaseEnds() - 1000) return

  switch (phase()) {
    case "delay":
      startRun("start delay is over")
      break
    case "resting":
      if (allowedNow()) startRun("delay time is over")
      else stopTrack("outside its schedule")
      break
    case "running":
      if (runIsCapped()) stopTrack("reached the longest time a track may stay on")
      else if (restSeconds() > 0 && allowedNow()) rest()
      else stopTrack("run time is over")
      break
  }
}

def windowEnded() {
  // Sunrise or sunset can land a minute or two from where it was worked out to be the day before.
  if (currentWindow()) armWindowEnd()
  else checkWindow()
}

// --- What the trains do --------------------------------------------------------------------------------------

private void beginTrack(String reason) {
  long delay = startDelaySeconds()
  if (settings.startStatus == "On" || (settings.startStatus == "Delay" && delay == 0)) {
    startRun(reason)
  } else if (settings.startStatus == "Delay") {
    setPhase("delay")
    armPhaseTimer()
    turnOff()
    log.info "${app.label}: waiting ${delay.intdiv(60)} minutes to start (${reason})"
  } else {
    // Off and Not Set are the same thing: only its virtual switch will run this track.
    stopTrack("start status is ${settings.startStatus ?: 'Not Set'}")
  }
}

private void startRun(String reason) {
  // The master may have gone off while this was on its way.
  if (!parent.masterIsOn()) {
    shutDown("master switch is off")
    return
  }
  setPhase("running")
  // The off is scheduled before the on is sent, so no failure between the two can leave a train with no off.
  armPhaseTimer()
  trackDevices().each { device -> send(device, "on") }
  trackSwitch()?.on()
  log.info "${app.label}: ON (${reason})"
}

private void rest() {
  setPhase("resting")
  armPhaseTimer()
  turnOff()
  log.info "${app.label}: OFF for ${restSeconds().intdiv(60)} minutes (run time is over)"
}

private void stopTrack(String reason) {
  boolean wasOff = phase() == "off"
  setPhase("off")
  unschedule("phaseEnded")
  turnOff()
  if (wasOff) debug "off (${reason})"
  else log.info "${app.label}: OFF (${reason})"
}

// Sent whatever the devices say their state is: a lost report is no reason to skip an off.
private void turnOff() {
  trackDevices().each { device -> send(device, "off") }
  trackSwitch()?.off()
}

// Z-Wave commands do get lost. Until a device reports off, keep telling it - which also means one turned on at the
// wall goes off again within a minute. The way to run a track by hand is its virtual switch.
private void repeatOff() {
  if (phase() == "running") return
  List stillOn = trackDevices().findAll { it.currentValue("switch") == "on" }
  if (!stillOn) {
    if (atomicState.offRepeats) atomicState.offRepeats = 0
    return
  }
  int repeats = ((atomicState.offRepeats ?: 0) as Integer) + 1
  atomicState.offRepeats = repeats
  // Once an hour in the log, or an unplugged outlet would fill it.
  if (repeats % 60 == 1) {
    log.warn "${app.label}: should be off, turning off again: ${stillOn.collect { it.displayName }.join(', ')}"
  }
  stillOn.each { device -> send(device, "off") }
}

// One device failing must not keep the command from the rest of the track.
private void send(device, String command) {
  try {
    if (command == "on") device.on()
    else device.off()
  } catch (Exception e) {
    log.error "${app.label}: could not turn ${command} ${device}: ${e.message}"
  }
}

// --- Phases and their timing ----------------------------------------------------------------------------------

private String phase() {
  return atomicState.phase ?: "off"
}

private void setPhase(String name) {
  // The start goes first: read between the two writes, a new phase with an old start would look overdue.
  atomicState.phaseStarted = now()
  atomicState.phase = name
}

// Worked out from the start and the settings, never stored, so a changed setting cannot leave a stale end behind.
private long phaseEnds() {
  long seconds = 0
  switch (phase()) {
    case "delay":
      seconds = startDelaySeconds()
      break
    case "running":
      seconds = runIsCapped() ? parent.maxRunSeconds() : runSeconds()
      break
    case "resting":
      seconds = restSeconds()
      break
  }
  long started = (atomicState.phaseStarted ?: 0) as Long
  return started + seconds * 1000
}

private void armPhaseTimer() {
  long seconds = (phaseEnds() - now() + 999).intdiv(1000)
  if (seconds < 1) seconds = 1
  runIn(seconds, "phaseEnded")
  debug "${phase()} for ${seconds} more seconds"
}

private long runSeconds() {
  return ((settings.runMinutes ?: 0) as Long) * 60
}

private long restSeconds() {
  return ((settings.restMinutes ?: 0) as Long) * 60
}

private long startDelaySeconds() {
  return ((settings.startDelayMinutes ?: 0) as Long) * 60
}

// Continuous still has an end: no switch here is ever turned on without an off to follow it.
private boolean runIsCapped() {
  return runSeconds() == 0 || runSeconds() > parent.maxRunSeconds()
}

// --- Schedule -------------------------------------------------------------------------------------------------

// Asked afresh every minute rather than set as a cron at save time, so sunset moves with the season and a window
// that opened while the hub was restarting is still noticed.
private void checkWindow() {
  if (!settings.scheduleEnable) {
    if (atomicState.windowOpen) atomicState.windowOpen = false
    return
  }
  boolean wasOpen = atomicState.windowOpen == true
  boolean isOpen = currentWindow() != null
  if (isOpen && !wasOpen) {
    atomicState.windowOpen = true
    armWindowEnd()
    // A track already started by hand keeps going; the window's end will stop it.
    if (phase() == "off") beginTrack("schedule began")
  } else if (wasOpen && !isOpen) {
    atomicState.windowOpen = false
    stopTrack("schedule ended")
  }
}

private void armWindowEnd() {
  Map window = currentWindow()
  if (window) runOnce(new Date(window.end as Long), "windowEnded")
}

private boolean allowedNow() {
  return !settings.scheduleEnable || currentWindow() != null
}

// The window we are inside, or null. Yesterday's is looked at too, for one that runs past midnight.
private Map currentWindow() {
  long dayLimit = 18 * 3600 * 1000
  boolean usesSun = (settings.startType ?: "time") != "time" || (settings.endType ?: "time") != "time"
  for (int day in [0, -1]) {
    Long begins = boundary("start", day)
    Long ends = boundary("end", day)
    if (begins == null || ends == null) return null
    if (ends <= begins) ends = boundary("end", day + 1)
    // "5:30 pm to sunset" has nothing to run once sunset is before 5:30. Without this it would run until the next
    // day's sunset.
    boolean inverted = usesSun && (ends - begins) > dayLimit
    if (!inverted && dayChosen(day) && now() >= begins && now() < ends) {
      return [begins: begins, end: ends]
    }
  }
  return null
}

private Long boundary(String which, int day) {
  String type = settings[which + "Type"] ?: "time"
  Date base = null
  int offset = 0
  if (type == "time") {
    String time = settings[which + "Time"]
    if (time) base = timeToday(time, location.timeZone)
  } else {
    // Today's sun stands in for yesterday's and tomorrow's. They differ by a minute or two, and the window is worked
    // out again every minute, so by the time it matters the day is the right one.
    base = getSunriseAndSunset()[type]
    offset = (settings[which + "Offset"] ?: 0) as Integer
  }
  if (!base) {
    debug "no ${which} time for the schedule"
    return null
  }
  Calendar calendar = Calendar.getInstance(location.timeZone)
  calendar.setTime(base)
  calendar.add(Calendar.DAY_OF_MONTH, day)
  calendar.add(Calendar.MINUTE, offset)
  return calendar.getTimeInMillis()
}

// A window belongs to the day it begins on: Friday 8 pm to 1 am is Friday's.
private boolean dayChosen(int day) {
  if (!settings.days) return true
  Calendar calendar = Calendar.getInstance(location.timeZone)
  calendar.add(Calendar.DAY_OF_MONTH, day)
  return settings.days.contains(dayNames()[calendar.get(Calendar.DAY_OF_WEEK) - 1])
}

private List dayNames() {
  return ["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]
}

// --- Devices and logging -------------------------------------------------------------------------------------

private List trackDevices() {
  return (settings.trackDevices ?: []).findAll { it != null }
}

private String trackSwitchId() {
  return "trainops-track-${app.id}".toString()
}

private trackSwitch() {
  return getChildDevice(trackSwitchId())
}

private void debug(String message) {
  if (parent.debugOn()) log.debug "${app.label}: ${message}"
}
