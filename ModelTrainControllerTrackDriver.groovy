/**
 * Model Train Controller Track - the virtual device of one track, on a dashboard or in a rule. One driver serves every track.
 *
 * Version 1.5. It has its own number, apart from the app's (2026-12-15).
 *
 * It decides nothing. Each command is passed to the Model Train Controller app, which runs the track and then reports what
 * happened with sendEvent, so this never shows a track on that is not (2026-12-14).
 *
 * "tile" is what a dashboard's Attribute template shows: a working switch, with the time left underneath. It needed a
 * driver of our own because the hub's Virtual Switch has no attribute to hold it.
 */
metadata {
  definition(name: "Model Train Controller Track", namespace: "modelTrainController", author: "Model Train Controller") {
    capability "Actuator"
    capability "Switch"
    capability "SwitchLevel"
    // For a track that shows a contact sensor (2026-12-15). The app sets it; other tracks leave it empty.
    capability "ContactSensor"

    attribute "tile", "string"
  }
}

def on() {
  parent?.trackOn(device.deviceNetworkId)
}

def off() {
  parent?.trackOff(device.deviceNetworkId)
}

def setLevel(level, duration = null) {
  parent?.trackSetLevel(device.deviceNetworkId, level)
}
