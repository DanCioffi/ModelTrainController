/**
 * Model Train Controller Contact Sensor - the virtual device of a contact sensor track, on a dashboard or in a rule.
 *
 * Version 1.0. It has its own number, apart from the app's and the track driver's (2026-12-15).
 *
 * A driver of its own, by the owner's choice (2026-12-15), so that only these devices show as contact sensors. Like the
 * track driver it decides nothing: on and off go to the Model Train Controller app, which reports with sendEvent. The
 * switch is the device the sensor turns on, "contact" is the sensor itself, and "tile" is the switch with its countdown
 * for a dashboard's Attribute template.
 */
metadata {
  definition(name: "Model Train Controller Contact Sensor", namespace: "modelTrainController",
             author: "Model Train Controller") {
    capability "Actuator"
    capability "Switch"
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
