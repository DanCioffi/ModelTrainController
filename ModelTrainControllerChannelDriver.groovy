/**
 * Model Train Controller Channel - one output of the Shelly RGBWW driver's Shelly, as a dimmer that shows its current.
 *
 * Version 1.1. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("I want the current on the Motor Control - Track n tiles"). The hub's own
 * Generic Component Dimmer, which the Shelly driver's outputs had until then, keeps only switch and level, so the
 * current the Shelly measures had nowhere to go but the Shelly's own device. This is that dimmer with amperage added,
 * and a tile attribute the Model Train Controller app fills with its own page for the dashboard: the switch, the level
 * and the current together.
 *
 * Commands go to the parent driver, which sends them to the Shelly, and the parent sets what this shows from what the
 * Shelly reports back.
 *
 * With the app's master switch off, On and Set Level are refused and message says why (1.1, 2027-01-01, the owner's
 * request: "display a message that Off, On and Set Level can't be changed and why and I want them disabled if
 * possible"). Hubitat cannot grey out a command's button, so refusing it is as near as this gets. Off, and a level of 0,
 * always go through: an output that is on when it should not be must never be one that cannot be turned off.
 */
metadata {
  definition(name: "Model Train Controller Channel", namespace: "modelTrainController", author: "Model Train Controller",
             importUrl: "https://raw.githubusercontent.com/DanCioffi/ModelTrainController/main/ModelTrainControllerChannelDriver.groovy") {
    capability "Actuator"
    capability "Switch"
    capability "SwitchLevel"
    capability "CurrentMeter"
    capability "Refresh"

    attribute "tile", "string"
    attribute "message", "string"

    // Called by the app with the page it serves for this device's dashboard tile.
    command "setTile", [[name: "html", type: "STRING"]]
    // Called by the app, each minute and as the master changes: on or off.
    command "setMasterState", [[name: "master", type: "ENUM", constraints: ["on", "off"]]]
  }
}

void installed() {
  sendEvent(name: "switch", value: "off")
}

// The parent's readings: switch, level and amperage.
void parse(List events) {
  events.each { if (it.name != "tile") sendEvent(it) }
}

void parse(String description) {
}

void on() {
  if (refused("On")) return
  parent?.componentOn(device)
}

void off() {
  parent?.componentOff(device)
}

void setLevel(level, duration = null) {
  if (((level ?: 0) as BigDecimal) > 0 && refused("Set Level")) return
  parent?.componentSetLevel(device, level, duration)
}

void refresh() {
  parent?.componentRefresh(device)
}

// The app says the master is off again every minute. Not heard for three, the app has been removed or this output is no
// longer a track's, and it must not stay refused for ever.
void setMasterState(String master) {
  if (master == "off") {
    state.masterOffAt = now()
    runIn(180, "masterUnknown")
    sendEvent(name: "message", value: "Master switch is off: On and Set Level are disabled, so no train can start. Turn the master switch on to use them.")
  } else {
    masterUnknown()
  }
}

void masterUnknown() {
  unschedule("masterUnknown")
  state.remove("masterOffAt")
  sendEvent(name: "message", value: "Ready")
}

private boolean refused(String command) {
  if (state.masterOffAt == null || now() - (state.masterOffAt as Long) > 180000) return false
  log.warn "${device.displayName}: ${command} was not sent, as the master switch is off. Turn the master switch on first."
  return true
}

// The hub drops an event that changes nothing, so the app can send this as often as it likes.
void setTile(String html) {
  sendEvent(name: "tile", value: html)
}
