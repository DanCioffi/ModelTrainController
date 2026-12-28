/**
 * Model Train Controller Channel - one output of the Shelly RGBWW driver's Shelly, as a dimmer that shows its current.
 *
 * Version 1.0. It has its own number, apart from the app's.
 *
 * Written 2026-12-28 at the owner's request ("I want the current on the Motor Control - Track n tiles"). The hub's own
 * Generic Component Dimmer, which the Shelly driver's outputs had until then, keeps only switch and level, so the
 * current the Shelly measures had nowhere to go but the Shelly's own device. This is that dimmer with amperage added,
 * and a tile attribute the Model Train Controller app fills with its own page for the dashboard: the switch, the level
 * and the current together.
 *
 * It holds no logic. Commands go to the parent driver, which sends them to the Shelly, and the parent sets what this
 * shows from what the Shelly reports back.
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

    // Called by the app with the page it serves for this device's dashboard tile.
    command "setTile", [[name: "html", type: "STRING"]]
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
  parent?.componentOn(device)
}

void off() {
  parent?.componentOff(device)
}

void setLevel(level, duration = null) {
  parent?.componentSetLevel(device, level, duration)
}

void refresh() {
  parent?.componentRefresh(device)
}

// The hub drops an event that changes nothing, so the app can send this as often as it likes.
void setTile(String html) {
  sendEvent(name: "tile", value: html)
}
