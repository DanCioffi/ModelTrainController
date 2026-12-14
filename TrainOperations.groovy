/**
 * Train Operations - the parent app.
 *
 * Holds the master on/off switch, the list of tracks, and the once-a-minute check that backs up every track's own
 * timer. What a single track does, and when, is in TrainOperationsTrack.groovy (2026-12-14).
 */
definition(
  name: "Train Operations",
  namespace: "trainops",
  author: "Train Operations",
  description: "Runs model train tracks from a master switch, each on its own schedule",
  category: "Convenience",
  singleInstance: true,
  iconUrl: "",
  iconX2Url: ""
)

preferences {
  page(name: "mainPage")
}

def mainPage() {
  dynamicPage(name: "mainPage", title: "Train Operations", install: true, uninstall: true) {
    // Tracks cannot be added to an app the hub has not finished installing, so the first visit is only for Done.
    if (app.getInstallationState() != "COMPLETE") {
      section {
        paragraph "Click <b>Done</b> to install, then open Train Operations again to add your tracks."
      }
    } else {
      section("<b>Status</b>") {
        paragraph "Master switch: <b>${masterStatus()}</b>"
        getChildApps().each { track ->
          paragraph track.statusLine()
        }
      }
      section("<b>Tracks</b>") {
        app(name: "tracks", appName: "Train Operations Track", namespace: "trainops",
            title: "Add a track", multiple: true)
      }
    }
    section("<b>Safety</b>") {
      input "maxHours", "number", title: "Longest any track may stay on without a break (hours, 1 to 168)",
            description: "Also applies to a track whose run time is 0 (continuous)",
            defaultValue: 12, range: "1..168", required: true
    }
    section("<b>Logging</b>") {
      input "logEnable", "bool", title: "Debug logging (turns itself off after 30 minutes)", defaultValue: false
    }
  }
}

// --- Lifecycle -------------------------------------------------------------------------------------------------

def installed() {
  initialize()
}

def updated() {
  unsubscribe()
  unschedule()
  initialize()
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
  // On the minute, so a track scheduled for 7:00 starts at 7:00 and not at some second in the minute after it.
  schedule("0 * * * * ?", "everyMinute")
  if (settings.logEnable) runIn(1800, "logsOff")
}

def uninstalled() {
  eachTrack("shut down") { track -> track.shutDown("Train Operations was removed") }
  getChildDevices().each { device -> deleteChildDevice(device.deviceNetworkId) }
}

// --- Events and timers -----------------------------------------------------------------------------------------

def masterHandler(evt) {
  log.info "Master switch turned ${evt.value}"
  if (evt.value == "on") {
    eachTrack("start") { track -> track.masterTurnedOn() }
  } else {
    eachTrack("shut down") { track -> track.shutDown("master switch is off") }
  }
}

// The second timer behind every off. The tracks time themselves; if one of those timers is lost, this finds it.
def everyMinute() {
  boolean masterOn = masterIsOn()
  eachTrack("check") { track -> track.everyMinute(masterOn) }
}

def logsOff() {
  app.updateSetting("logEnable", [value: "false", type: "bool"])
  log.info "Debug logging turned off"
}

// One track's failure must not stop the others from being turned off, so each is called on its own.
private void eachTrack(String action, Closure work) {
  getChildApps().each { track ->
    try {
      work(track)
    } catch (Exception e) {
      log.error "Could not ${action} track ${track.label}: ${e.message}"
    }
  }
}

// --- What the tracks ask of their parent -----------------------------------------------------------------------

// A master switch that has been deleted reads as off: off is the safe answer when there is no answer.
boolean masterIsOn() {
  return masterSwitch()?.currentValue("switch", true) == "on"
}

long maxRunSeconds() {
  long hours = (settings.maxHours ?: 12) as Long
  if (hours < 1) hours = 1
  return hours * 3600
}

boolean debugOn() {
  return settings.logEnable == true
}

// Two tracks sharing a device would fight over it, each turning off what the other had turned on.
List sharedWith(String trackAppId, List ids) {
  return getChildApps().findAll { track ->
    track.id.toString() != trackAppId && track.deviceIds().any { ids.contains(it) }
  }.collect { it.label }
}

// --- Master switch ---------------------------------------------------------------------------------------------

private String masterId() {
  return "trainops-master-${app.id}".toString()
}

private masterSwitch() {
  return getChildDevice(masterId())
}

private String masterStatus() {
  if (!masterSwitch()) return "missing - click Done to create it again"
  return masterIsOn() ? "On" : "Off"
}
