/**
 * Model Train Controller Channel - one output of the Shelly RGBWW driver's Shelly, as a dimmer that shows its current.
 *
 * Version 1.3. It has its own number, apart from the app's.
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
 *
 * Set Master Switch State turns the app's master switch on or off from here (1.2, 2027-01-01). In 1.1 it was Set Master
 * State, only the app's way of telling this device what the master was, and the owner pressed it and nothing happened.
 * The output's parent is the Shelly, not the app, so the request is an event the app listens for.
 *
 * For the same reason the Shelly's own tile goes through here (1.3, 2027-01-01): shelly is the Shelly's state for the app
 * to read, and Set Shelly Tile hands the app's page on to the Shelly's device.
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
    attribute "masterSwitch", "string"
    attribute "shelly", "string"
    attribute "statusTile", "string"

    // Called by the app with the page it serves for this device's dashboard tile.
    command "setTile", [[name: "html", type: "STRING"]]
    command "setShellyTile", [[name: "html", type: "STRING"]]
    command "setShellyMessage", [[name: "text", type: "STRING"]]
    // on or off from the owner. The app uses it as well, each minute and as the master changes, with "is on" or "is off".
    command "setMasterSwitchState", [[name: "Master switch", type: "ENUM", constraints: ["on", "off"]]]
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

void setMasterSwitchState(String master) {
  if (master == "on" || master == "off") {
    askForMaster(master)
  } else if (master == "is off") {
    heard("off")
    state.masterOffAt = now()
    sendEvent(name: "message", value: "Master switch is off: On and Set Level are disabled, so no train can start. Turn the master switch on to use them.")
  } else if (master == "is on") {
    heard("on")
    state.remove("masterOffAt")
    sendEvent(name: "message", value: "Ready")
  }
}

// The app says what the master is every minute. Not heard for three, the app has been removed or this output is no
// longer a track's, and it must not stay refused for ever.
private void heard(String master) {
  state.heardAt = now()
  runIn(180, "masterUnknown")
  sendEvent(name: "masterSwitch", value: master)
}

// The app acts on "turn on" and "turn off", and answers with what the master then is.
private void askForMaster(String to) {
  if (state.heardAt == null || now() - (state.heardAt as Long) > 180000) {
    String why = "The master switch was not turned ${to}: no track in Model Train Controller uses this channel, or the app needs Save clicked."
    log.warn "${device.displayName}: ${why}"
    sendEvent(name: "message", value: why)
    return
  }
  log.info "${device.displayName}: asking for the master switch to be turned ${to}"
  sendEvent(name: "masterSwitch", value: "turn " + to, isStateChange: true)
}

void masterUnknown() {
  state.remove("masterOffAt")
  state.remove("heardAt")
  sendEvent(name: "masterSwitch", value: "unknown")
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

void setShellyTile(String html) {
  parent?.setShellyTile(html)
}

void setShellyMessage(String text) {
  parent?.setShellyMessage(text)
}
