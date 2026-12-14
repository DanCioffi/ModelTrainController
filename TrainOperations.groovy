/**
 * Train Operations - up to 12 model train tracks, run from one master switch.
 *
 * One app holds every track (2026-12-14: "set it to a limit of 12 tracks and display each one as needed"). Each track
 * has a number, 1 to 12, and everything belonging to it is saved under that number: the settings t3_name, t3_devices,
 * and the atomicState values t3_phase, t3_phaseStarted are all track 3's.
 *
 * A track is always in one of four phases:
 *   off      - not running, and nothing pending
 *   delay    - waiting out the start delay
 *   running  - the devices are on; the only phase in which they are
 *   resting  - between runs, waiting to run again
 * The track's virtual switch is on in "running" and off in the other three. For a track with a dimmer it is a virtual
 * dimmer instead, so a dashboard can set the level as well (2026-12-14: "can the track controls be live on a Hubitat
 * dashboard?").
 *
 * Everything saved goes in atomicState, never state: timers can overlap, and the two share one store, so a late save
 * of state could undo a phase change.
 */
definition(
  name: "Train Operations",
  namespace: "trainops",
  author: "Train Operations",
  description: "Runs up to 12 model train tracks from a master switch, each on its own schedule",
  category: "Convenience",
  singleInstance: true,
  iconUrl: "",
  iconX2Url: ""
)

preferences {
  page(name: "mainPage")
}

// --- The page --------------------------------------------------------------------------------------------------

def mainPage() {
  dynamicPage(name: "mainPage", title: "Train Operations", install: true, uninstall: true) {
    List tracks = trackList()
    int open = openTrack()

    section("<b>Outlets, switches and relays</b>") {
      // The app cannot turn off a device that is no longer selected, so the lists are locked while a track runs.
      if (tracks.any { phase(it) == "running" }) {
        paragraph "In use: ${deviceNames(allDevices())}. Turn the master switch off to change this list."
      } else {
        input(name: "allDevices", type: "capability.switch",
              title: "Every outlet, switch, relay or motor control the trains use",
              description: "Choose them all here, then give each track its own below",
              multiple: true, required: true, submitOnChange: true)
      }
    }

    section("<b>Tracks</b>") {
      paragraph "Master switch: <b>${masterStatus()}</b>"
      tracks.each { n ->
        paragraph statusLine(n)
        if (n != open) input(name: "edit${n}".toString(), type: "button", title: "Edit ${trackName(n)}")
      }
    }

    if (open > 0) trackSections(open)

    section {
      Integer unfinished = tracks.find { !trackComplete(it) }
      if (unfinished != null) {
        paragraph "To add another track, first finish track ${unfinished}: ${whatIsMissing(unfinished)}."
      } else if (tracks.size() < maxTracks()) {
        input(name: "add", type: "button", title: "Add another track (${tracks.size()} of ${maxTracks()} used)")
      } else {
        paragraph "All ${maxTracks()} tracks are in use."
      }
      paragraph "Click <b>Done</b> to save. A new track gets its virtual switch, and can run, only after that."
    }

    section("<b>Safety</b>") {
      input(name: "maxHours", type: "number",
            title: "Longest any track may stay on without a break (hours, 1 to 168)",
            description: "Also applies to a track whose run time is 0 (continuous)",
            defaultValue: 12, range: "1..168", required: true)
    }
    section("<b>Logging</b>") {
      input(name: "logEnable", type: "bool", title: "Debug logging (turns itself off after 30 minutes)",
            defaultValue: false)
    }
  }
}

private void trackSections(int n) {
  section("<b>Track ${n}: settings</b>") {
    input(name: key(n, "name"), type: "text", title: "Track name", required: true, submitOnChange: true)
    Map free = freeDevices(n)
    if (phase(n) == "running") {
      paragraph "Running now: ${deviceNames(devices(n))}. Stop the track to change its devices."
      input(name: "stop${n}".toString(), type: "button", title: "Stop this track")
    } else if (free) {
      input(name: key(n, "devices"), type: "enum", title: "Outlet, switch or relay for this track",
            description: "Devices already used by another track are not listed",
            options: free, multiple: true, required: true, submitOnChange: true)
    } else {
      paragraph "<b>No outlet, switch or relay is free for this track.</b> Add one to the list at the top of the page."
    }
    if (sharedWith(n)) {
      paragraph "<b>Not allowed:</b> a device here is also used by ${sharedWith(n).join(', ')}. " +
                "Neither track will run until only one of them has it."
    }
    devices(n).findAll { hasLevel(it) }.each { device ->
      input(name: levelKey(n, device), type: "number", title: "Level for ${device.displayName} (0 to 100%)",
            description: "The level it is turned on at; 0 keeps it off",
            defaultValue: 100, range: "0..100", required: true)
    }

    input(name: key(n, "startStatus"), type: "enum", title: "Start status",
          description: "What the track does when the master is turned on or, if it has a schedule, when that begins",
          options: ["On", "Delay", "Off", "Not Set"], defaultValue: "Not Set", required: true, submitOnChange: true)
    if (startStatus(n) == "Delay") {
      input(name: key(n, "startDelayMinutes"), type: "number", title: "Minutes to wait before turning on",
            defaultValue: 5, range: "0..1440", required: true)
    }
    input(name: key(n, "runMinutes"), type: "number", title: "Run time in minutes (0 = run continuously)",
          defaultValue: 0, range: "0..10080", required: true)
    input(name: key(n, "restMinutes"), type: "number",
          title: "Delay time in minutes, off before running again (0 = run once, then stay off)",
          defaultValue: 0, range: "0..10080", required: true)

    input(name: key(n, "scheduleEnable"), type: "bool", title: "Run this track on a schedule",
          defaultValue: false, submitOnChange: true)
    if (setting(n, "scheduleEnable")) {
      boundaryInputs(n, "start", "Begin at")
      boundaryInputs(n, "end", "End at")
      input(name: key(n, "days"), type: "enum", title: "Only on these days (none = every day)",
            options: dayNames(), multiple: true)
      paragraph "The master switch must be on for the schedule to run. " +
                "An end earlier than the beginning means the next day."
    }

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
  if (button == "add") {
    addTrack()
    return
  }
  String action = button.replaceAll("[0-9]", "")
  int n = button.replaceAll("[^0-9]", "") as Integer
  if (!trackList().contains(n)) return

  atomicState.confirmRemove = action == "remove" ? n : 0
  switch (action) {
    case "edit":
      atomicState.openTrack = n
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

private int maxTracks() {
  return 12
}

// The numbers in use, lowest first. A new app starts with track 1, waiting to be filled in.
private List trackList() {
  return (atomicState.tracks ?: [1]).collect { it as Integer }.sort()
}

private int openTrack() {
  // Nothing opened or closed yet: show track 1, so a new app starts on its settings.
  int open = atomicState.openTrack == null ? 1 : atomicState.openTrack as Integer
  return trackList().contains(open) ? open : 0
}

private void addTrack() {
  List tracks = trackList()
  if (tracks.size() >= maxTracks() || tracks.any { !trackComplete(it) }) return
  // The lowest free number, so one left by a removed track is used again.
  Integer n = (1..maxTracks()).find { !tracks.contains(it) }
  atomicState.tracks = tracks + [n]
  atomicState.openTrack = n
}

private void removeTrack(int n) {
  String name = trackName(n)
  // A track that was never saved has not touched its devices, so leave them as they are.
  if (trackSwitch(n) || phase(n) != "off") stopTrack(n, "track was removed")
  if (trackSwitch(n)) deleteChildDevice(trackSwitchId(n))

  // Cleared completely, or the next track to be given this number would start with this one's settings.
  ["name", "devices", "startStatus", "startDelayMinutes", "runMinutes", "restMinutes", "scheduleEnable", "days",
   "startType", "startTime", "startOffset", "endType", "endTime", "endOffset"].each { app.removeSetting(key(n, it)) }
  allDevices().each { device ->
    app.removeSetting(levelKey(n, device))
    save(n, "sentLevel" + device.id, null)
    save(n, "liveLevel" + device.id, null)
  }
  ["phase", "phaseStarted", "windowOpen", "offRepeats", "label", "deviceNames"].each { save(n, it, null) }

  List left = trackList().findAll { it != n }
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
  if (!devices(n)) missing << "an outlet, switch or relay"
  if (sharedWith(n)) missing << "a device that ${sharedWith(n).join(', ')} does not use"
  if (setting(n, "scheduleEnable")) {
    if (boundaryType(n, "start") == "time" && !setting(n, "startTime")) missing << "a time to begin"
    if (boundaryType(n, "end") == "time" && !setting(n, "endTime")) missing << "a time to end"
  }
  return missing.join(", ")
}

// What track n may choose from, as id: name. The hub's own device picker cannot leave anything out, so the owner picks
// every device once and the tracks share them out from here (2026-12-14: "Do not allow them to be duplicated").
private Map freeDevices(int n) {
  List taken = trackList().findAll { it != n }.collectMany { deviceIds(it) }
  return allDevices().findAll { !taken.contains(it.id.toString()) }
                     .collectEntries { [(it.id.toString()): it.displayName] }
}

// The page never offers a device twice, but the app open in two browser windows could still save one twice. The tracks
// would then fight over it, each turning off what the other had turned on, so startRun refuses them both.
private List sharedWith(int n) {
  List ids = deviceIds(n)
  return trackList().findAll { other -> other != n && deviceIds(other).any { ids.contains(it) } }
                    .collect { trackName(it) }
}

// --- Lifecycle -------------------------------------------------------------------------------------------------

def installed() {
  initialize()
}

def updated() {
  unsubscribe()
  unschedule()
  initialize()
  eachTrack("resume") { n -> resumeAfterSave(n) }
}

def initialize() {
  if (!masterSwitch()) {
    def created = addChildDevice("hubitat", "Virtual Switch", masterId(),
                                 [name: "Train Operations Master", label: "Trains Master", isComponent: false])
    // A new master starts off: adding the app must never be what starts a train.
    created.off()
    log.info "Created the master switch, Trains Master"
  }
  subscribe(masterSwitch(), "switch", "masterHandler")
  eachTrack("set up") { n -> setUpTrack(n) }
  // Open the page on the list next time, unless there is a track still to finish.
  atomicState.openTrack = trackList().find { !trackComplete(it) } ?: 0
  atomicState.confirmRemove = 0

  // On the minute, so a track scheduled for 7:00 starts at 7:00 and not at some second in the minute after it.
  schedule("0 * * * * ?", "everyMinute")
  if (settings.logEnable) runIn(1800, "logsOff")
}

def uninstalled() {
  eachTrack("shut down") { n -> if (trackSwitch(n) || phase(n) != "off") stopTrack(n, "Train Operations was removed") }
  getChildDevices().each { device -> deleteChildDevice(device.deviceNetworkId) }
}

private void setUpTrack(int n) {
  boolean dimmable = devices(n).any { hasLevel(it) }
  // A plain switch cannot become a dimmer, so a track given its first dimmer gets a new one. The other way round is
  // left alone: a level nobody uses does no harm, and replacing the device would empty its dashboard tile.
  if (trackSwitch(n) && dimmable && trackComplete(n) && !hasLevel(trackSwitch(n))) {
    log.warn "${trackName(n)}: its virtual switch is now a virtual dimmer. Add it to your dashboards again."
    deleteChildDevice(trackSwitchId(n))
  }
  if (!trackSwitch(n)) {
    if (!trackComplete(n)) {
      log.warn "${trackName(n)}: not set up yet, it still needs ${whatIsMissing(n)}"
      return
    }
    def created = addChildDevice("hubitat", dimmable ? "Virtual Dimmer" : "Virtual Switch", trackSwitchId(n),
                                 [name: "Train Operations Track", label: trackName(n), isComponent: false])
    if (phase(n) == "running") showOn(n)
    else created.off()
    log.info "${trackName(n)}: created its virtual switch"
  }
  // Follow a rename of the track, but leave alone a label the owner has changed on the device itself.
  String before = saved(n, "label")
  if (before && before != trackName(n) && trackSwitch(n).label == before) trackSwitch(n).setLabel(trackName(n))
  save(n, "label", trackName(n))
  warnOfRemovedDevices(n)
  // What is on the page has now been saved, and takes over from anything set on a dashboard before it.
  devices(n).each { device -> save(n, "liveLevel" + device.id, null) }
  subscribe(trackSwitch(n), "switch", "trackSwitchHandler")
  if (hasLevel(trackSwitch(n))) {
    subscribe(trackSwitch(n), "level", "trackLevelHandler")
    showLevel(n)
  }
}

// Clicking Done while a track is mid-run must not restart it: it carries on, timed by the settings as they are now.
private void resumeAfterSave(int n) {
  String current = phase(n)
  if (saved(n, "windowOpen")) armWindowEnd(n)
  if (current == "off") return

  if (!masterIsOn()) {
    shutDown(n, "master switch is off")
  } else if (!allowedNow(n)) {
    stopTrack(n, "outside its schedule")
  } else if (current == "delay" && startStatus(n) != "Delay") {
    beginTrack(n, "start status changed")
  } else if (current == "resting" && restSeconds(n) == 0) {
    stopTrack(n, "no longer set to run again")
  } else {
    armPhaseTimer(n)
    if (current == "running") applyLevels(n)
  }
}

// A level changed on the page during a run takes effect on Done. One that reports off is left alone, unless it was the
// level of 0 that kept it off: somebody may have turned it off at the wall.
private void applyLevels(int n) {
  devices(n).findAll { hasLevel(it) }.each { device ->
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
  if (evt.value == "on") eachTrack("start") { n -> masterTurnedOn(n) }
  else eachTrack("shut down") { n -> if (trackSwitch(n) || phase(n) != "off") shutDown(n, "master switch is off") }
}

// Turning a track's virtual switch by hand is the manual override. The app turns it too, and always sets the phase
// first, so a switch that already agrees with the phase was turned by the app and is ignored.
def trackSwitchHandler(evt) {
  Integer n = trackOf(evt)
  if (n == null) return
  // An event can arrive after the switch has moved on again. Only where it is now counts.
  if (trackSwitch(n).currentValue("switch", true) != evt.value) return

  boolean running = phase(n) == "running"
  if (evt.value == "on" && !running) {
    if (masterIsOn()) {
      // Moving a dashboard slider turns the dimmer on too, and the two events come in either order. Take the level
      // first, or the train would set off at the old one.
      takeLevel(n)
      startRun(n, "turned on by hand")
    } else {
      log.info "${trackName(n)}: cannot be turned on while the master switch is off"
      trackSwitch(n).off()
    }
  } else if (evt.value == "off" && running) {
    stopTrack(n, "turned off by hand")
  }
}

// The track's level was moved on a dashboard, or by a rule or a voice assistant.
def trackLevelHandler(evt) {
  Integer n = trackOf(evt)
  if (n != null) takeLevel(n)
}

private Integer trackOf(evt) {
  return trackList().find { trackSwitch(it)?.id?.toString() == evt.deviceId?.toString() }
}

// The second timer behind every off. Each track also has its own; if one of those is lost, this finds it.
def everyMinute() {
  boolean masterOn = masterIsOn()
  eachTrack("check") { n -> checkTrack(n, masterOn) }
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
  if (setting(n, "scheduleEnable")) {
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

private void beginTrack(int n, String reason) {
  String status = startStatus(n)
  long delay = startDelaySeconds(n)
  if (status == "On" || (status == "Delay" && delay == 0)) {
    startRun(n, reason)
  } else if (status == "Delay") {
    setPhase(n, "delay")
    armPhaseTimer(n)
    turnOff(n)
    log.info "${trackName(n)}: waiting ${delay.intdiv(60)} minutes to start (${reason})"
  } else {
    // Off and Not Set are the same thing: only its virtual switch will run this track.
    stopTrack(n, "start status is ${status}")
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
  showOn(n)
  log.info "${trackName(n)}: ON (${reason})"
}

private void rest(int n) {
  setPhase(n, "resting")
  armPhaseTimer(n)
  turnOff(n)
  log.info "${trackName(n)}: OFF for ${restSeconds(n).intdiv(60)} minutes (run time is over)"
}

private void stopTrack(int n, String reason) {
  boolean wasOff = phase(n) == "off"
  setPhase(n, "off")
  turnOff(n)
  if (wasOff) debug "${trackName(n)}: off (${reason})"
  else log.info "${trackName(n)}: OFF (${reason})"
}

// Sent whatever the devices say their state is: a lost report is no reason to skip an off.
private void turnOff(int n) {
  devices(n).each { device -> send(n, device, "off") }
  trackSwitch(n)?.off()
}

// Z-Wave commands do get lost. Until a device reports off, keep telling it - which also means one turned on at the
// wall goes off again within a minute. The way to run a track by hand is its virtual switch.
private void repeatOff(int n) {
  if (phase(n) == "running") return
  List stillOn = devices(n).findAll { it.currentValue("switch") == "on" }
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
  try {
    if (command == "on" && hasLevel(device)) {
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
    log.error "${trackName(n)}: could not turn ${command} ${device}: ${e.message}"
  }
}

// --- Levels from a dashboard ----------------------------------------------------------------------------------

// The track has one level and may have several dimmers. It shows the highest of them, and moving it sets them all.
private int trackLevel(int n) {
  return devices(n).findAll { hasLevel(it) }.collect { levelFor(n, it) }.max() ?: 0
}

// Shown by an event, not with setLevel(): that command would also turn the virtual dimmer on, and so start the train.
private void showLevel(int n) {
  trackSwitch(n).sendEvent(name: "level", value: trackLevel(n), unit: "%")
}

// The same for on: a virtual dimmer may pick a level of its own when told to turn on, which would reach the train.
private void showOn(int n) {
  def track = trackSwitch(n)
  if (track && hasLevel(track)) track.sendEvent(name: "switch", value: "on")
  else track?.on()
}

private void takeLevel(int n) {
  if (!hasLevel(trackSwitch(n)) || !devices(n).any { hasLevel(it) }) return
  int level = (trackSwitch(n).currentValue("level", true) ?: 0) as Integer
  // The same as the track's own level means the app put it there.
  if (level == trackLevel(n)) return

  if (level <= 0) {
    // Zero is a way of saying off. It is not kept, or the next on would do nothing.
    if (phase(n) == "running") stopTrack(n, "level set to 0")
    showLevel(n)
    return
  }
  devices(n).findAll { hasLevel(it) }.each { device ->
    // Saved twice: the setting for the page to show, and liveLevel because a changed setting may not be readable until
    // the hub next runs the app.
    save(n, "liveLevel" + device.id, level)
    app.updateSetting(levelKey(n, device), [value: level, type: "number"])
    if (phase(n) == "running") send(n, device, "on")
  }
  log.info "${trackName(n)}: level set to ${level}%"
}

// --- Phases and their timing ----------------------------------------------------------------------------------

private String phase(int n) {
  return saved(n, "phase") ?: "off"
}

private void setPhase(int n, String name) {
  // The start goes first: read between the two writes, a new phase with an old start would look overdue.
  save(n, "phaseStarted", now())
  save(n, "phase", name)
}

private void endPhase(int n) {
  // A timer left over from an earlier phase must not cut this one short.
  if (now() < phaseEnds(n) - 1000) return

  switch (phase(n)) {
    case "delay":
      startRun(n, "start delay is over")
      break
    case "resting":
      if (allowedNow(n)) startRun(n, "delay time is over")
      else stopTrack(n, "outside its schedule")
      break
    case "running":
      if (runIsCapped(n)) stopTrack(n, "reached the longest time a track may stay on")
      else if (restSeconds(n) > 0 && allowedNow(n)) rest(n)
      else stopTrack(n, "run time is over")
      break
  }
}

// Worked out from the start and the settings, never stored, so a changed setting cannot leave a stale end behind.
private long phaseEnds(int n) {
  long seconds = 0
  switch (phase(n)) {
    case "delay":
      seconds = startDelaySeconds(n)
      break
    case "running":
      seconds = runIsCapped(n) ? maxRunSeconds() : runSeconds(n)
      break
    case "resting":
      seconds = restSeconds(n)
      break
  }
  long started = (saved(n, "phaseStarted") ?: 0) as Long
  return started + seconds * 1000
}

// All the tracks share one handler, so overwrite has to be false or each would cancel the others' timers. The ones
// left over from a track's earlier phases are harmless: endPhase checks the clock first.
private void armPhaseTimer(int n) {
  long seconds = (phaseEnds(n) - now() + 999).intdiv(1000)
  if (seconds < 1) seconds = 1
  runIn(seconds, "phaseEnded", [overwrite: false, data: [track: n]])
  debug "${trackName(n)}: ${phase(n)} for ${seconds} more seconds"
}

private long runSeconds(int n) {
  return minutes(n, "runMinutes", 0) * 60
}

private long restSeconds(int n) {
  return minutes(n, "restMinutes", 0) * 60
}

private long startDelaySeconds(int n) {
  return minutes(n, "startDelayMinutes", 5) * 60
}

// The default has to match the one shown on the page: a number the owner left as it was may never have been saved.
private long minutes(int n, String name, long unset) {
  def value = setting(n, name)
  return value == null ? unset : value as Long
}

private long maxRunSeconds() {
  long hours = (settings.maxHours ?: 12) as Long
  if (hours < 1) hours = 1
  return hours * 3600
}

// Continuous still has an end: no switch here is ever turned on without an off to follow it.
private boolean runIsCapped(int n) {
  return runSeconds(n) == 0 || runSeconds(n) > maxRunSeconds()
}

// --- Schedule -------------------------------------------------------------------------------------------------

// Asked afresh every minute rather than set as a cron at save time, so sunset moves with the season and a window
// that opened while the hub was restarting is still noticed.
private void checkWindow(int n) {
  boolean wasOpen = saved(n, "windowOpen") == true
  if (!setting(n, "scheduleEnable")) {
    if (wasOpen) save(n, "windowOpen", false)
    return
  }
  boolean isOpen = currentWindow(n) != null
  if (isOpen && !wasOpen) {
    save(n, "windowOpen", true)
    armWindowEnd(n)
    // A track already started by hand keeps going; the window's end will stop it.
    if (phase(n) == "off") beginTrack(n, "schedule began")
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
  return !setting(n, "scheduleEnable") || currentWindow(n) != null
}

// The window we are inside, or null. Yesterday's is looked at too, for one that runs past midnight.
private Map currentWindow(int n) {
  long longestSunWindow = 18 * 3600 * 1000
  boolean usesSun = boundaryType(n, "start") != "time" || boundaryType(n, "end") != "time"
  for (int day in [0, -1]) {
    Long begins = boundary(n, "start", day)
    Long ends = boundary(n, "end", day)
    if (begins == null || ends == null) return null
    if (ends <= begins) ends = boundary(n, "end", day + 1)
    // "5:30 pm to sunset" has nothing to run once sunset is before 5:30. Without this it would run until the next
    // day's sunset.
    boolean inverted = usesSun && (ends - begins) > longestSunWindow
    if (!inverted && dayChosen(n, day) && now() >= begins && now() < ends) {
      return [begins: begins, end: ends]
    }
  }
  return null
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
  return setting(n, "name") ?: "Track " + n
}

private String startStatus(int n) {
  return setting(n, "startStatus") ?: "Not Set"
}

// A device removed from the hub is a normal thing to find here, not an error. The app's own virtual switches are left
// out: a track that controlled a track's switch would be turning itself on and off.
private List allDevices() {
  List own = getChildDevices().collect { it.id.toString() }
  return (settings.allDevices ?: []).findAll { it != null && !own.contains(it.id.toString()) }
}

// The track's setting holds ids; the devices themselves come from the list at the top of the page.
private List devices(int n) {
  List ids = [setting(n, "devices") ?: []].flatten().collect { it.toString() }
  return allDevices().findAll { ids.contains(it.id.toString()) }
}

// Asked of the command rather than the model, so the Zooz ZEN56 RGBW dimmer (2026-12-14) counts whichever driver it is
// using, and so does any other dimmer.
private boolean hasLevel(device) {
  return device.hasCommand("setLevel")
}

private String levelKey(int n, device) {
  return key(n, "level" + device.id)
}

private int levelFor(int n, device) {
  def value = saved(n, "liveLevel" + device.id)
  if (value == null) value = settings[levelKey(n, device)]
  int level = value == null ? 100 : value as Integer
  return level < 0 ? 0 : (level > 100 ? 100 : level)
}

private List deviceIds(int n) {
  return devices(n).collect { it.id.toString() }
}

private String deviceNames(List list) {
  return list.collect { it.displayName }.join(", ")
}

private String trackSwitchId(int n) {
  return "trainops-" + app.id + "-track-" + n
}

private trackSwitch(int n) {
  return getChildDevice(trackSwitchId(n))
}

private String statusLine(int n) {
  String until = new Date(phaseEnds(n)).format("EEE h:mm a", location.timeZone)
  String text = "Off"
  if (!trackSwitch(n)) text = "Not saved yet"
  switch (phase(n)) {
    case "delay":
      text = "Delayed, starts " + until
      break
    case "running":
      text = "<b>On</b>, until " + until + " at the latest"
      break
    case "resting":
      text = "Off, runs again " + until
      break
  }
  return n + ". " + trackName(n) + ": " + text
}

// --- Master switch and logging -------------------------------------------------------------------------------

private String masterId() {
  return "trainops-master-" + app.id
}

private masterSwitch() {
  return getChildDevice(masterId())
}

// A master switch that has been deleted reads as off: off is the safe answer when there is no answer.
private boolean masterIsOn() {
  return masterSwitch()?.currentValue("switch", true) == "on"
}

private String masterStatus() {
  if (!masterSwitch()) return "created when you click Done"
  return masterIsOn() ? "On" : "Off"
}

private void debug(String message) {
  if (settings.logEnable) log.debug message
}
